// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import app.shootbox.application.AppException
import app.shootbox.application.ChangelogItem
import app.shootbox.application.FailureKind
import app.shootbox.application.RevisionDetail
import app.shootbox.application.RevisionRequest
import app.shootbox.application.RevisionService
import app.shootbox.application.RevisionStatus
import app.shootbox.application.UploadInit
import app.shootbox.domain.AssetId
import app.shootbox.domain.FieldError
import app.shootbox.domain.ValidationException
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull

@Serializable
data class RevisionDto(
    val number: Int,
    val label: String? = null,
    val note: String? = null,
    val filename: String,
    val state: String,
    val status: String,
    val approved: Boolean,
    val approvedAt: String? = null,
    val approvedBy: String? = null,
    val createdBy: String,
    val createdAt: String,
    val visibleToClient: Boolean,
    val resolvesCommentIds: List<String>,
    val commentCount: Int,
    val openCommentCount: Int,
    val width: Int? = null,
    val height: Int? = null,
)

@Serializable
data class RevisionStartedDto(
    val revision: RevisionDto,
    val upload: UploadDto,
)

@Serializable
data class ChangelogEntryDto(
    val at: String,
    val actor: String,
    val code: String,
    val summary: String,
    val revision: Int,
)

private fun RevisionDetail.toDto() =
    RevisionDto(
        revision.number,
        revision.label,
        revision.note,
        revision.filename,
        revision.state.name.lowercase(),
        status.wire(),
        revision.approved,
        revision.approvedAt?.toString(),
        revision.approvedBy,
        revision.createdBy,
        revision.createdAt.toString(),
        revision.visibleToClient,
        revision.resolvesCommentIds,
        commentCount,
        openCommentCount,
        revision.width,
        revision.height,
    )

private fun RevisionStatus.wire() = name.lowercase().replace('_', '-')

private fun ChangelogItem.toDto() = ChangelogEntryDto(at.toString(), actor, code, summary, revision)

private fun revisionNumber(call: ApplicationCall): Int =
    call.parameters["revisionNumber"]?.toIntOrNull()?.takeIf { it >= 1 }
        ?: throw AppException(FailureKind.NOT_FOUND, "revision.not_found")

private fun ApplicationCall.assetId() = AssetId(uuidOr404(parameters["assetId"], "asset.not_found"))

fun Route.revisionRoutes(
    authn: Authn,
    revisions: RevisionService,
) {
    get("/assets/{assetId}/revisions") {
        val actor = authn.actor(call)
        call.respond(mapOf("items" to revisions.list(actor, call.assetId()).map { it.toDto() }))
    }
    post("/assets/{assetId}/revisions") {
        val p = authn.principal(call)
        val input = parseRevisionRequest(call.receive<JsonObject>())
        val started = revisions.start(p, call.assetId(), input)
        val detail = RevisionDetail(started.revision, RevisionStatus.AWAITING_APPROVAL, 0, 0)
        call.respond(HttpStatusCode.Created, RevisionStartedDto(detail.toDto(), started.upload.toDto()))
    }
    post("/assets/{assetId}/revisions/{revisionNumber}/approve") {
        val actor = authn.actor(call)
        call.respond(revisions.approve(actor, call.assetId(), revisionNumber(call)).toDto())
    }
    delete("/assets/{assetId}/revisions/{revisionNumber}/approve") {
        val actor = authn.actor(call)
        call.respond(revisions.withdraw(actor, call.assetId(), revisionNumber(call)).toDto())
    }
    get("/assets/{assetId}/changelog") {
        val actor = authn.actor(call)
        call.respond(mapOf("items" to revisions.changelog(actor, call.assetId()).map { it.toDto() }))
    }
}

private fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun parseRevisionRequest(body: JsonObject): RevisionRequest {
    val errors = mutableListOf<FieldError>()

    fun text(name: String): String? {
        val el = body[name]
        if (el != null && el !is JsonNull && el.text() == null) errors += FieldError(name, "revision.$name.invalid")
        return el.text()
    }

    fun flag(name: String): Boolean? {
        val el = body[name] ?: return null
        return (el as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
            ?: null.also { errors += FieldError(name, "revision.$name.invalid") }
    }
    val label = text("label")
    val note = text("note")
    val notify = flag("notifyClient")
    val visible = flag("visibleToClient")
    val resolves = parseIds(body["resolvesCommentIds"], errors)
    val upload = parseUpload(body["upload"], errors)
    if (errors.isNotEmpty()) throw ValidationException(errors)
    return RevisionRequest(label, note, notify, visible, resolves, upload)
}

private fun parseUpload(
    el: JsonElement?,
    errors: MutableList<FieldError>,
): UploadInit? {
    if (el == null || el is JsonNull) return null
    val o = el as? JsonObject
    if (o == null) {
        errors += FieldError("upload", "revision.upload.invalid")
        return null
    }
    val size = (o["size"] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
    return UploadInit(o["filename"].text(), size, o["contentType"].text(), o["sha256"].text())
}

private fun parseIds(
    el: JsonElement?,
    errors: MutableList<FieldError>,
): List<String>? {
    if (el == null || el is JsonNull) return null
    val list = el as? JsonArray
    if (list == null) {
        errors += FieldError("resolvesCommentIds", "revision.resolves.invalid")
        return null
    }
    return list.mapIndexed { i, item ->
        item.text() ?: "".also { errors += FieldError("resolvesCommentIds[$i]", "revision.resolves.unknown") }
    }
}
