// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import app.shootbox.application.AppException
import app.shootbox.application.AssetFilter
import app.shootbox.application.AssetPageKey
import app.shootbox.application.AssetService
import app.shootbox.application.AssetSort
import app.shootbox.application.FailureKind
import app.shootbox.application.UploadInit
import app.shootbox.application.UploadService
import app.shootbox.domain.AssetId
import app.shootbox.domain.AssetKind
import app.shootbox.domain.ColorLabel
import app.shootbox.domain.FieldError
import app.shootbox.domain.Flag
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
        label = q.enumParam<ColorLabel>("label"),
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
        val visible =
            (body["earlierVersionsVisible"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
                ?: throw ValidationException(listOf(FieldError("earlierVersionsVisible", "request.boolean_required")))
        call.respond(assets.setEarlierVersionsVisible(p, id, visible).toDto())
    }
    delete("/assets/{assetId}") {
        val p = authn.principal(call)
        assets.delete(p, AssetId(uuidOr404(call.parameters["assetId"], "asset.not_found")))
        call.respond(HttpStatusCode.NoContent)
    }
}

internal const val MAX_STARS = 5
private const val MAX_ACTOR_ID = 64

private fun invalidParam(
    field: String,
    code: String,
): Nothing = throw ValidationException(listOf(FieldError(field, code)))
