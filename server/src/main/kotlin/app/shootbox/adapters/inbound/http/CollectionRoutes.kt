// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import app.shootbox.application.AppException
import app.shootbox.application.CollectionPhoto
import app.shootbox.application.CollectionPhotoKey
import app.shootbox.application.CollectionService
import app.shootbox.application.CollectionSummary
import app.shootbox.application.FailureKind
import app.shootbox.application.ObjectStorage
import app.shootbox.domain.FieldError
import app.shootbox.domain.ValidationException
import io.ktor.http.ContentDisposition
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receive
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondOutputStream
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import java.util.Base64
import java.util.UUID

@Serializable
data class CollectionDto(
    val id: String,
    val name: String,
    val photoCount: Int,
    val shootCount: Int,
    val coverAssetIds: List<String>,
    val createdAt: String,
    val updatedAt: String,
)

@Serializable
data class CollectionAssetDto(
    val assetId: String,
    val filename: String,
    val kind: String,
    val shootId: String,
    val shootName: String,
    val addedAt: String,
)

@Serializable
data class CollectionAssetPageDto(
    val items: List<CollectionAssetDto>,
    val nextCursor: String? = null,
)

private fun CollectionSummary.toDto() =
    CollectionDto(
        collection.id,
        collection.name,
        photoCount,
        shootCount,
        coverAssetIds.map { it.value },
        collection.createdAt.toString(),
        collection.updatedAt.toString(),
    )

private fun CollectionPhoto.toDto() =
    CollectionAssetDto(assetId.value, filename, kind.name.lowercase(), shootId.value, shootName, addedAt.toString())

private fun encodeKey(k: CollectionPhotoKey) =
    Base64.getUrlEncoder().withoutPadding().encodeToString(
        "${k.addedAt.toEpochMilli()}\u0000${k.assetId}".toByteArray(),
    )

private fun decodeKey(raw: String): CollectionPhotoKey {
    val parts = runCatching { String(Base64.getUrlDecoder().decode(raw)).split('\u0000') }.getOrNull()
    val ms = parts?.getOrNull(0)?.toLongOrNull()
    val id = parts?.getOrNull(1)?.takeIf { it.isNotEmpty() }
    if (parts == null || parts.size != 2 || ms == null || id == null) {
        throw ValidationException(listOf(FieldError("cursor", "request.cursor.invalid")))
    }
    return CollectionPhotoKey(Instant.ofEpochMilli(ms), id)
}

private const val DEFAULT_LIMIT = 60

private fun ApplicationCall.collectionId() = uuidOr404(parameters["collectionId"], "collection.not_found")

private fun ApplicationCall.assetIdParam() = uuidOr404(parameters["assetId"], "asset.not_found")

private fun nameOf(body: JsonObject): String? = (body["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun assetIdsOf(body: JsonObject): List<String> {
    val arr = body["assetIds"] as? JsonArray ?: invalidIds()
    return arr.map { el ->
        val raw = (el as? JsonPrimitive)?.takeIf { it.isString }?.content ?: invalidIds()
        runCatching { UUID.fromString(raw).toString() }.getOrNull() ?: invalidIds()
    }
}

private fun invalidIds(): Nothing =
    throw ValidationException(listOf(FieldError("assetIds", "collection.assets.invalid")))

fun Route.collectionRoutes(
    authn: Authn,
    collections: CollectionService,
    storage: ObjectStorage,
) {
    get("/collections") {
        val list = collections.list(authn.principal(call))
        call.response.header(HttpHeaders.CacheControl, "no-store")
        call.respond(mapOf("items" to list.map { it.toDto() }))
    }
    post("/collections") {
        val p = authn.principal(call)
        call.respond(HttpStatusCode.Created, collections.create(p, nameOf(call.receive<JsonObject>())).toDto())
    }
    get("/collections/{collectionId}") {
        call.response.header(HttpHeaders.CacheControl, "no-store")
        call.respond(collections.get(authn.principal(call), call.collectionId()).toDto())
    }
    patch("/collections/{collectionId}") {
        val p = authn.principal(call)
        call.respond(collections.rename(p, call.collectionId(), nameOf(call.receive<JsonObject>())).toDto())
    }
    delete("/collections/{collectionId}") {
        collections.delete(authn.principal(call), call.collectionId())
        call.respond(HttpStatusCode.NoContent)
    }
    get("/collections/{collectionId}/assets") {
        val p = authn.principal(call)
        val q = call.request.queryParameters
        val limit = q.intParam("limit", 1..CollectionService.MAX_PAGE) ?: DEFAULT_LIMIT
        val page = collections.photos(p, call.collectionId(), q["cursor"]?.let(::decodeKey), limit)
        call.response.header(HttpHeaders.CacheControl, "no-store")
        call.respond(CollectionAssetPageDto(page.items.map { it.toDto() }, page.next?.let(::encodeKey)))
    }
    post("/collections/{collectionId}/assets") {
        val p = authn.principal(call)
        val ids = assetIdsOf(call.receive<JsonObject>())
        call.respond(mapOf("added" to collections.add(p, call.collectionId(), ids)))
    }
    delete("/collections/{collectionId}/assets/{assetId}") {
        collections.remove(authn.principal(call), call.collectionId(), call.assetIdParam())
        call.respond(HttpStatusCode.NoContent)
    }
    get("/collections/{collectionId}/download") {
        val p = authn.principal(call)
        val id = call.collectionId()
        if (!archiveSlots.tryAcquire()) {
            call.response.header(HttpHeaders.RetryAfter, "30")
            throw AppException(FailureKind.TOO_MANY_REQUESTS, "download.busy")
        }
        try {
            val archive = collections.archive(p, id)
            call.response.header(HttpHeaders.CacheControl, "no-store")
            call.response.header(
                HttpHeaders.ContentDisposition,
                ContentDisposition.Attachment
                    .withParameter(ContentDisposition.Parameters.FileName, zipName(archive.name))
                    .toString(),
            )
            call.respondOutputStream(ContentType.Application.Zip) { writeZip(archive.entries, storage) }
        } finally {
            archiveSlots.release()
        }
    }
    get("/assets/{assetId}/collections") {
        val list = collections.containing(authn.principal(call), call.assetIdParam())
        call.response.header(HttpHeaders.CacheControl, "no-store")
        call.respond(mapOf("items" to list.map { mapOf("id" to it.id, "name" to it.name) }))
    }
}
