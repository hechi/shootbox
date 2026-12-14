// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import app.shootbox.application.ReviewChangeRequest
import app.shootbox.application.ReviewPullFilter
import app.shootbox.application.ReviewRecord
import app.shootbox.application.ReviewService
import app.shootbox.domain.ApiScope
import app.shootbox.domain.AssetId
import app.shootbox.domain.ColorLabel
import app.shootbox.domain.FieldError
import app.shootbox.domain.Flag
import app.shootbox.domain.Optional
import app.shootbox.domain.Resolution
import app.shootbox.domain.ReviewChange
import app.shootbox.domain.ShootId
import app.shootbox.domain.Stars
import app.shootbox.domain.TEAM_ACTOR
import app.shootbox.domain.ValidationException
import io.ktor.http.Parameters
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.util.UUID

private val writeScopes = setOf(ApiScope.WRITE, ApiScope.LABELS)
private val readScopes = setOf(ApiScope.READ, ApiScope.WRITE, ApiScope.LABELS)
private const val CURSOR_PREFIX = "r1-"

fun Route.reviewRoutes(
    authn: Authn,
    reviews: ReviewService,
) {
    markRoutes(authn, reviews)
    picksRoute(authn, reviews)
    pullRoute(authn, reviews)
    applyRoute(authn, reviews)
}

private fun Route.markRoutes(
    authn: Authn,
    reviews: ReviewService,
) {
    for ((path, field) in listOf("rating" to "stars", "labels" to "labels", "flag" to "flag", "like" to "liked")) {
        put("/assets/{assetId}/$path") {
            val p = authn.actor(call, writeScopes)
            val body = call.receive<JsonObject>()
            val errors = mutableListOf<FieldError>()
            val change = parseChange(body, "", errors, only = field)
            if (field !in body) errors += FieldError(field, "review.$field.required")
            if (errors.isNotEmpty()) throw ValidationException(errors)
            val id = AssetId(uuidOr404(call.parameters["assetId"], "asset.not_found"))
            call.respond(reviews.set(p, id, change).toJson())
        }
    }
}

private fun Route.picksRoute(
    authn: Authn,
    reviews: ReviewService,
) {
    get("/assets/{assetId}/picks") {
        val p = authn.principal(call, readScopes)
        val picks = reviews.picks(p, AssetId(uuidOr404(call.parameters["assetId"], "asset.not_found")))
        call.respond(
            buildJsonObject {
                put("feedback", Json.encodeToJsonElement(picks.feedback.toDto(picks.clients)))
                put("quiet", buildJsonArray { picks.quiet.forEach { add(JsonPrimitive(it)) } })
                put(
                    "items",
                    buildJsonArray {
                        picks.items.forEach { pick ->
                            add(
                                buildJsonObject {
                                    put("actor", pick.record.updatedBy.orEmpty())
                                    put("actorKind", if (pick.actorId == TEAM_ACTOR) "team" else "client")
                                    put("state", pick.record.toJson())
                                },
                            )
                        }
                    },
                )
            },
        )
    }
}

private fun Route.pullRoute(
    authn: Authn,
    reviews: ReviewService,
) {
    get("/shoots/{shootId}/reviews") {
        val p = authn.principal(call, readScopes)
        val query = PullQuery.parse(call.request.queryParameters)
        val shootId = ShootId(uuidOr404(call.parameters["shootId"], "shoot.not_found"))
        val pull = reviews.pull(p, shootId, query.sinceMs, query.filter)
        call.respond(
            buildJsonObject {
                put("items", buildJsonArray { pull.items.forEach { add(it.toJson()) } })
                put("nextCursor", "$CURSOR_PREFIX${pull.cursorMs}")
            },
        )
    }
}

private fun Route.applyRoute(
    authn: Authn,
    reviews: ReviewService,
) {
    post("/shoots/{shootId}/selection:send") {
        val shootId = ShootId(uuidOr404(call.parameters["shootId"], "shoot.not_found"))
        val files = reviews.sendSelection(authn.actor(call), shootId)
        call.respond(buildJsonObject { put("files", files) })
    }
    post("/shoots/{shootId}/reviews:apply") {
        val p = authn.principal(call, writeScopes)
        val body = call.receive<JsonObject>()
        val shootId = ShootId(uuidOr404(call.parameters["shootId"], "shoot.not_found"))
        val (resolution, changes) = parseApply(body)
        val outcome = reviews.apply(p, shootId, resolution, changes)
        call.respond(
            buildJsonObject {
                put("applied", buildJsonArray { outcome.applied.forEach { add(it.toJson()) } })
                put(
                    "conflicts",
                    buildJsonArray {
                        outcome.conflicts.forEach { c ->
                            add(
                                buildJsonObject {
                                    put("assetId", c.local.assetId.value)
                                    put("local", c.local.toJson())
                                    put("remote", c.remote.toJson())
                                },
                            )
                        }
                    },
                )
            },
        )
    }
}

private class PullQuery(
    val sinceMs: Long?,
    val filter: ReviewPullFilter,
) {
    companion object {
        fun parse(q: Parameters) =
            PullQuery(
                q.parsed("since", ::parseCursor),
                ReviewPullFilter(
                    q.intParam("minStars", 1..MAX_STARS),
                    q.labelsParam("labels"),
                    q.enumParam<Flag>("flag"),
                ),
            )
    }
}

private fun parseCursor(raw: String): Long? =
    raw
        .takeIf { it.startsWith(CURSOR_PREFIX) }
        ?.removePrefix(CURSOR_PREFIX)
        ?.toLongOrNull()
        ?.takeIf { it >= 0 }

private fun app.shootbox.application.ReviewDeltaRow.toJson(): JsonObject =
    buildJsonObject {
        put("assetId", record.assetId.value)
        put("filename", filename)
        contentHash?.let { put("contentHash", it) }
        put("state", record.toJson())
    }

/** Absent fields stay unchanged. `null` clears a flag, `[]` the labels. Errors are collected, not thrown. */
internal fun parseChange(
    body: JsonObject,
    prefix: String,
    errors: MutableList<FieldError>,
    only: String? = null,
): ReviewChange {
    fun <T> field(
        name: String,
        absent: T,
        parse: (JsonElement?) -> T?,
    ): T {
        if ((only != null && only != name) || name !in body) return absent
        return parse(body[name]) ?: absent.also { errors += FieldError("$prefix$name", "review.$name.invalid") }
    }
    return ReviewChange(
        stars = field("stars", null, ::parseStars),
        labels = field("labels", null, ::parseLabels),
        flag =
            field(
                "flag",
                Optional.Unchanged,
            ) { el -> pickOrClear(el, Flag.entries)?.let { Optional.Set(it.value) } },
        liked = field("liked", null, ::parseBoolean),
    )
}

private fun parseStars(el: JsonElement?): Stars? =
    (el as? JsonPrimitive)
        ?.takeIf { !it.isString }
        ?.intOrNull
        ?.takeIf { it in Stars.RANGE }
        ?.let(::Stars)

/** A JSON list of color names, each at most once. An empty list is no label. Anything else is not valid. */
private fun parseLabels(el: JsonElement?): Set<ColorLabel>? =
    (el as? JsonArray)?.let { list ->
        labelSet(list.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content })
    }

private fun parseBoolean(el: JsonElement?): Boolean? = (el as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull

private class Picked<T>(
    val value: T?,
)

/** JSON `null` gives a [Picked] with no value (clear). A valid lower-case name gives that value. Else null. */
private fun <T : Enum<T>> pickOrClear(
    el: JsonElement?,
    entries: List<T>,
): Picked<T>? =
    when {
        el == null || el is JsonNull -> Picked(null)
        el is JsonPrimitive && el.isString ->
            entries.firstOrNull { it.name.lowercase() == el.content }?.let {
                Picked(
                    it,
                )
            }
        else -> null
    }

private fun parseApply(body: JsonObject): Pair<Resolution, List<ReviewChangeRequest>> {
    val errors = mutableListOf<FieldError>()
    val resolution =
        parseResolution(body["resolution"])
            ?: Resolution.REPORT.also { errors += FieldError("resolution", "review.resolution.invalid") }
    val list = body["changes"] as? JsonArray
    if (list == null) errors += FieldError("changes", "review.changes.required")
    val changes = list?.mapIndexedNotNull { i, el -> parseChangeRequest(i, el, errors) }.orEmpty()
    if (errors.isNotEmpty()) throw ValidationException(errors)
    return resolution to changes
}

private fun parseResolution(el: JsonElement?): Resolution? =
    when ((el as? JsonPrimitive)?.takeIf { it.isString }?.content) {
        null -> Resolution.REPORT.takeIf { el == null }
        "report" -> Resolution.REPORT
        "prefer-local" -> Resolution.PREFER_LOCAL
        "prefer-remote" -> Resolution.PREFER_REMOTE
        else -> null
    }

private fun parseChangeRequest(
    i: Int,
    el: JsonElement,
    errors: MutableList<FieldError>,
): ReviewChangeRequest? {
    val at = "changes[$i]."
    val obj = el as? JsonObject
    if (obj == null) {
        errors += FieldError("changes[$i]", "review.change.invalid")
        return null
    }
    val id =
        (obj["assetId"] as? JsonPrimitive)
            ?.takeIf {
                it.isString
            }?.content
            ?.let { runCatching { UUID.fromString(it).toString() }.getOrNull() }
    if (id == null) errors += FieldError("${at}assetId", "review.asset.unknown")
    val base = (obj["baseVersion"] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull?.takeIf { it >= 0 }
    if (base == null) errors += FieldError("${at}baseVersion", "review.base_version.invalid")
    val change = parseChange(obj, at, errors)
    return if (id != null && base != null) ReviewChangeRequest(AssetId(id), base, change) else null
}

private fun ReviewRecord.toJson(): JsonObject =
    buildJsonObject {
        put("assetId", assetId.value)
        put("stars", state.stars.value)
        put("labels", buildJsonArray { state.labels.names().forEach { add(JsonPrimitive(it)) } })
        put("flag", state.flag?.name?.lowercase())
        put("liked", state.liked)
        put("version", state.version)
        updatedAt?.let { put("updatedAt", it.toString()) }
        updatedBy?.let { put("updatedBy", it) }
    }

private fun ReviewChangeRequest.toJson(): JsonObject =
    buildJsonObject {
        put("assetId", assetId.value)
        put("baseVersion", baseVersion)
        change.stars?.let { put("stars", it.value) }
        change.labels?.let { set -> put("labels", buildJsonArray { set.names().forEach { add(JsonPrimitive(it)) } }) }
        (change.flag as? Optional.Set)?.let { put("flag", it.value?.name?.lowercase()) }
        change.liked?.let { put("liked", it) }
    }
