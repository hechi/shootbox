// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import app.shootbox.application.AppException
import app.shootbox.application.AssetChange
import app.shootbox.application.AssetFilter
import app.shootbox.application.AssetPageKey
import app.shootbox.application.AssetService
import app.shootbox.application.AssetSort
import app.shootbox.application.FailureKind
import app.shootbox.application.UploadInit
import app.shootbox.application.UploadService
import app.shootbox.domain.AssetId
import app.shootbox.domain.AssetKind
import app.shootbox.domain.FieldError
import app.shootbox.domain.Flag
import app.shootbox.domain.Optional
import app.shootbox.domain.ShootId
import app.shootbox.domain.ValidationException
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.server.request.receive
import io.ktor.server.request.receiveStream
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import java.util.Base64
import java.util.UUID

internal fun uuidOr404(
    raw: String?,
    code: String,
): String =
    runCatching { UUID.fromString(raw) }.getOrNull()?.toString() ?: throw AppException(FailureKind.NOT_FOUND, code)

private fun encodeAssetCursor(k: AssetPageKey) =
    Base64.getUrlEncoder().withoutPadding().encodeToString("${k.sortValue}\u0000${k.id}".toByteArray())

private fun decodeAssetCursor(raw: String): AssetPageKey {
    val text = runCatching { String(Base64.getUrlDecoder().decode(raw)) }.getOrNull()
    val parts = text?.split('\u0000')
    if (parts == null || parts.size != 2 || parts[1].isEmpty()) {
        throw ValidationException(listOf(FieldError("cursor", "request.cursor.invalid")))
    }
    return AssetPageKey(parts[0], parts[1])
}

private const val DEFAULT_PAGE = 50

fun Route.assetRoutes(
    authn: Authn,
    uploads: UploadService,
    assets: AssetService,
) {
    get("/shoots/{shootId}/assets") {
        val p = authn.actor(call)
        val q = call.request.queryParameters
        val limit =
            q["limit"]?.let {
                it.toIntOrNull()?.takeIf { n -> n in 1..AssetService.MAX_LIMIT }
                    ?: invalidParam("limit", "request.limit.invalid")
            }
        val filter = parseAssetFilter(q)
        val shootId = ShootId(uuidOr404(call.parameters["shootId"], "shoot.not_found"))
        val page = assets.list(p, shootId, filter, q["cursor"]?.let(::decodeAssetCursor), limit ?: DEFAULT_PAGE)
        call.respond(
            AssetPageDto(page.items.map { it.toDto() }, page.next?.let(::encodeAssetCursor), page.counts?.toDto()),
        )
    }
    post("/shoots/{shootId}/assets") {
        val p = authn.principal(call)
        val body = call.receive<UploadInitRequest>()
        val shootId = ShootId(uuidOr404(call.parameters["shootId"], "shoot.not_found"))
        val view = uploads.initiate(p, shootId, UploadInit(body.filename, body.size, body.contentType, body.sha256))
        call.respond(HttpStatusCode.Created, view.toDto())
    }
    uploadRoutes(authn, uploads)
    assetItemRoutes(authn, assets)
}

private fun parseAssetFilter(q: Parameters): AssetFilter {
    val sort =
        when (q["sort"]) {
            null, "name" -> AssetSort.NAME
            "date" -> AssetSort.DATE
            "stars" -> AssetSort.STARS
            "likes" -> AssetSort.LIKES
            else -> invalidParam("sort", "request.sort.invalid")
        }
    return AssetFilter(
        kind = q.enumParam<AssetKind>("kind"),
        sort = sort,
        minStars = q.intParam("minStars", 1..MAX_STARS),
        labels = q.labelsParam("labels"),
        hasLabel = q.boolParam("hasLabel"),
        flag = q.enumParam<Flag>("flag"),
        liked = q.boolParam("liked"),
        hasComments = q.boolParam("hasComments"),
        markedBy =
            q["markedBy"]?.takeIf { it.isNotBlank() }?.also {
                if (it.length >
                    MAX_ACTOR_ID
                ) {
                    invalidParam("markedBy", "request.marked_by.invalid")
                }
            },
    )
}

private fun Route.uploadRoutes(
    authn: Authn,
    uploads: UploadService,
) {
    get("/uploads/{uploadId}") {
        val p = authn.principal(call)
        call.respond(uploads.status(p, uuidOr404(call.parameters["uploadId"], "upload.not_found")).toDto())
    }
    put("/uploads/{uploadId}/parts/{partNumber}") {
        val p = authn.principal(call)
        val id = uuidOr404(call.parameters["uploadId"], "upload.not_found")
        val number =
            call.parameters["partNumber"]?.toIntOrNull() ?: invalidParam("partNumber", "upload.part.out_of_range")
        val part = call.receiveStream().use { uploads.putPart(p, id, number, it) }
        call.respond(PartDto(part.number, part.size, part.sha256))
    }
    post("/uploads/{uploadId}/complete") {
        val p = authn.principal(call)
        val asset = uploads.complete(p, uuidOr404(call.parameters["uploadId"], "upload.not_found"))
        call.respond(HttpStatusCode.Accepted, asset.toDto())
    }
}

private fun Route.assetItemRoutes(
    authn: Authn,
    assets: AssetService,
) {
    get("/assets/{assetId}") {
        val p = authn.actor(call)
        call.respond(assets.view(p, AssetId(uuidOr404(call.parameters["assetId"], "asset.not_found"))).toDto())
    }
    patch("/assets/{assetId}") {
        val p = authn.principal(call)
        val id = AssetId(uuidOr404(call.parameters["assetId"], "asset.not_found"))
        val body = call.receive<JsonObject>()
        call.respond(assets.update(p, id, parseAssetChange(body)).toDto())
    }
    delete("/assets/{assetId}") {
        val p = authn.principal(call)
        assets.delete(p, AssetId(uuidOr404(call.parameters["assetId"], "asset.not_found")))
        call.respond(HttpStatusCode.NoContent)
    }
}

/** The fields of `PATCH /assets/{id}` that were sent. Wrong types are field errors; no known field is `body`. */
internal fun parseAssetChange(body: JsonObject): AssetChange {
    val errors = mutableListOf<FieldError>()
    val change =
        AssetChange(
            earlierVersionsVisible = body["earlierVersionsVisible"]?.let { parseVisible(it, errors) },
            filename = body["filename"]?.let { parseFilename(it, errors) },
            caption = body["caption"]?.let { parseCaption(it, errors) } ?: Optional.Unchanged,
            tags = body["tags"]?.let { parseTags(it, errors) },
        )
    if (errors.isNotEmpty()) throw ValidationException(errors)
    if (change == AssetChange()) throw ValidationException(listOf(FieldError("body", "request.nothing_to_change")))
    return change
}

private fun parseVisible(
    el: JsonElement,
    errors: MutableList<FieldError>,
): Boolean? =
    (el as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
        ?: null.also { errors += FieldError("earlierVersionsVisible", "request.boolean_required") }

private fun parseFilename(
    el: JsonElement,
    errors: MutableList<FieldError>,
): String? =
    (el as? JsonPrimitive)?.takeIf { it.isString }?.content
        ?: null.also { errors += FieldError("filename", "asset.filename.invalid") }

private fun parseCaption(
    el: JsonElement,
    errors: MutableList<FieldError>,
): Optional<String> =
    when {
        el is JsonNull -> Optional.Set(null)
        el is JsonPrimitive && el.isString -> Optional.Set(el.content)
        else -> Optional.Unchanged.also { errors += FieldError("caption", "asset.caption.invalid") }
    }

private fun parseTags(
    el: JsonElement,
    errors: MutableList<FieldError>,
): List<String>? {
    val items = (el as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
    if (items == null || items.any { it == null }) {
        errors += FieldError("tags", "asset.tags.invalid")
        return null
    }
    return items.filterNotNull()
}

internal const val MAX_STARS = 5
private const val MAX_ACTOR_ID = 64

private fun invalidParam(
    field: String,
    code: String,
): Nothing = throw ValidationException(listOf(FieldError(field, code)))
