// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import app.shootbox.application.Actor
import app.shootbox.application.AnnotationInput
import app.shootbox.application.AnnotationService
import app.shootbox.application.CommentInput
import app.shootbox.application.CommentPatch
import app.shootbox.application.CommentService
import app.shootbox.domain.AssetId
import app.shootbox.domain.Comment
import app.shootbox.domain.FieldError
import app.shootbox.domain.Point
import app.shootbox.domain.Shape
import app.shootbox.domain.ShapeType
import app.shootbox.domain.Timecode
import app.shootbox.domain.ValidationException
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

@Serializable
data class TimecodeDto(
    val startMs: Long,
    val endMs: Long? = null,
)

@Serializable
data class CommentDto(
    val id: String,
    val assetId: String,
    val author: String,
    val authorIsClient: Boolean,
    val body: String,
    val timecode: TimecodeDto? = null,
    val revision: Int,
    val resolved: Boolean,
    val createdAt: String,
    val editedAt: String? = null,
    val resolvedInRevision: Int? = null,
)

@Serializable
data class ShapeDto(
    val type: String,
    val color: String? = null,
    val points: List<List<Double>>,
)

@Serializable
data class AnnotationDto(
    val id: String,
    val assetId: String,
    val author: String,
    val authorIsClient: Boolean,
    val shape: ShapeDto,
    val note: String? = null,
    val timecode: TimecodeDto? = null,
    val revision: Int,
    val mine: Boolean = false,
    val createdAt: String,
)

private fun Timecode.toDto() = TimecodeDto(startMs, endMs)

private fun Comment.toDto() =
    CommentDto(
        id,
        assetId.value,
        author.name,
        author.isClient,
        body,
        timecode?.toDto(),
        revision,
        resolved,
        createdAt.toString(),
        editedAt?.toString(),
        resolvedInRevision,
    )

private fun app.shootbox.domain.Annotation.toDto(mine: Boolean) =
    AnnotationDto(
        id,
        assetId.value,
        author.name,
        author.isClient,
        ShapeDto(shape.type.name.lowercase(), shape.color, shape.points.map { listOf(it.x, it.y) }),
        note,
        timecode?.toDto(),
        revision,
        mine,
        createdAt.toString(),
    )

private fun ApplicationCall.assetId() = AssetId(uuidOr404(parameters["assetId"], "asset.not_found"))

fun Route.commentRoutes(
    authn: Authn,
    comments: CommentService,
    annotations: AnnotationService,
) {
    get("/assets/{assetId}/comments") {
        val actor = authn.actor(call)
        call.respond(mapOf("items" to comments.list(actor, call.assetId()).map { it.toDto() }))
    }
    post("/assets/{assetId}/comments") {
        val actor = authn.actor(call)
        val input = parseCommentInput(call.receive<JsonObject>())
        call.respond(HttpStatusCode.Created, comments.create(actor, call.assetId(), input).toDto())
    }
    patch("/comments/{commentId}") {
        val actor = authn.actor(call)
        val patch = parseCommentPatch(call.receive<JsonObject>())
        call.respond(
            comments.update(actor, uuidOr404(call.parameters["commentId"], "comment.not_found"), patch).toDto(),
        )
    }
    delete("/comments/{commentId}") {
        val actor = authn.actor(call)
        comments.delete(actor, uuidOr404(call.parameters["commentId"], "comment.not_found"))
        call.respond(HttpStatusCode.NoContent)
    }
    annotationRoutes(authn, annotations)
}

private fun Route.annotationRoutes(
    authn: Authn,
    annotations: AnnotationService,
) {
    get("/assets/{assetId}/annotations") {
        val actor = authn.actor(call)
        val assetId = call.assetId()
        val items = annotations.list(actor, assetId)
        val mine = annotations.authoredBy(actor, assetId, items)
        call.respond(mapOf("items" to items.map { it.toDto(it.id in mine) }))
    }
    post("/assets/{assetId}/annotations") {
        val actor = authn.actor(call)
        val input = parseAnnotationInput(call.receive<JsonObject>())
        call.respond(HttpStatusCode.Created, annotations.create(actor, call.assetId(), input).toDto(mine = true))
    }
    delete("/annotations/{annotationId}") {
        val actor: Actor = authn.actor(call)
        annotations.delete(actor, uuidOr404(call.parameters["annotationId"], "annotation.not_found"))
        call.respond(HttpStatusCode.NoContent)
    }
}

// ---- reading request bodies. Wrong types become field errors, never exceptions ----

private fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.optionalInt(
    name: String,
    code: String,
    errors: MutableList<FieldError>,
): Int? {
    val el = this[name] ?: return null
    return (el as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull ?: null.also { errors += FieldError(name, code) }
}

private fun JsonObject.timecode(errors: MutableList<FieldError>): Timecode? {
    val el = this["timecode"] ?: return null
    if (el is JsonNull) return null
    val o = el as? JsonObject
    val start = o?.get("startMs").wholeNumber()
    val endEl = o?.get("endMs")
    val end = endEl.wholeNumber()
    val endOk = endEl == null || endEl is JsonNull || end != null
    if (start == null || !endOk) {
        errors += FieldError("timecode", "timecode.invalid")
        return null
    }
    return Timecode(start, end)
}

private fun JsonElement?.wholeNumber(): Long? = (this as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull

private fun parseCommentInput(body: JsonObject): CommentInput {
    val errors = mutableListOf<FieldError>()
    val text = body["body"]
    if (text != null && text !is JsonNull && text.text() == null) errors += FieldError("body", "comment.body.invalid")
    val input =
        CommentInput(text.text(), body.optionalInt("revision", "revision.invalid", errors), body.timecode(errors))
    if (errors.isNotEmpty()) throw ValidationException(errors)
    return input
}

private fun parseCommentPatch(body: JsonObject): CommentPatch {
    val errors = mutableListOf<FieldError>()
    val text = body["body"]
    if (text != null && text.text() == null) errors += FieldError("body", "comment.body.invalid")
    val resolvedEl = body["resolved"]
    val resolved = (resolvedEl as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
    if (resolvedEl != null && resolved == null) errors += FieldError("resolved", "comment.resolved.invalid")
    if (errors.isNotEmpty()) throw ValidationException(errors)
    return CommentPatch(text.text(), resolved)
}

private fun parseAnnotationInput(body: JsonObject): AnnotationInput {
    val errors = mutableListOf<FieldError>()
    val shape = parseShape(body["shape"], errors)
    val noteEl = body["note"]
    if (noteEl != null &&
        noteEl !is JsonNull &&
        noteEl.text() == null
    ) {
        errors += FieldError("note", "annotation.note.invalid")
    }
    val revision = body.optionalInt("revision", "revision.invalid", errors)
    val timecode = body.timecode(errors)
    if (errors.isNotEmpty() || shape == null) throw ValidationException(errors)
    return AnnotationInput(shape, noteEl.text(), revision, timecode)
}

private fun parseShape(
    el: JsonElement?,
    errors: MutableList<FieldError>,
): Shape? {
    val o = el as? JsonObject
    if (o == null) {
        errors += FieldError("shape", "annotation.shape.required")
        return null
    }
    val type = ShapeType.entries.firstOrNull { it.name.lowercase() == o["type"].text() }
    if (type == null) errors += FieldError("shape.type", "annotation.type.invalid")
    val colorEl = o["color"]
    if (colorEl != null &&
        colorEl !is JsonNull &&
        colorEl.text() == null
    ) {
        errors += FieldError("shape.color", "annotation.color.invalid")
    }
    val points = (o["points"] as? JsonArray)?.map { readPoint(it) }
    if (points == null || points.any { it == null }) {
        errors += FieldError("shape.points", "annotation.points.invalid")
        return null
    }
    if (type == null) return null
    val shape = Shape(type, points.filterNotNull(), colorEl.text())
    errors +=
        app.shootbox.domain.CommentRules
            .checkShape(shape)
    return shape
}

private fun readPoint(el: JsonElement): Point? {
    val xy = el as? JsonArray ?: return null
    if (xy.size != 2) return null
    val x = (xy[0] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
    val y = (xy[1] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
    return if (x != null && y != null) Point(x, y) else null
}
