// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import app.shootbox.application.ActivityFilter
import app.shootbox.application.ActivityItem
import app.shootbox.application.ActivityKey
import app.shootbox.application.ActivityPage
import app.shootbox.application.ActivityService
import app.shootbox.domain.FieldError
import app.shootbox.domain.ShootId
import app.shootbox.domain.ValidationException
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.Base64

@Serializable
data class EventDto(
    val id: String,
    val type: String,
    val shootId: String? = null,
    val shootName: String? = null,
    val assetId: String? = null,
    val actor: String,
    val actorKind: String,
    val message: String,
    val data: JsonObject,
    val at: String,
    val count: Int,
    val read: Boolean,
)

@Serializable
data class EventPageDto(
    val items: List<EventDto>,
    val nextCursor: String? = null,
    val unread: Int,
)

internal fun ActivityItem.toDto(): EventDto {
    val row = latest
    val type = ActivityService.typeOf(row.action).orEmpty()
    val data: Map<String, JsonElement> =
        row.data.filterKeys { it !in HIDDEN_DATA }.mapValues<String, String, JsonElement> { JsonPrimitive(it.value) } +
            ("count" to JsonPrimitive(count))
    return EventDto(
        row.id,
        type,
        row.shootId?.value,
        row.shootName,
        assetId?.value,
        row.actor,
        row.actorKind.name.lowercase(),
        "activity.$type",
        JsonObject(data),
        row.at.toString(),
        count,
        read,
    )
}

/** Entries kept for the audit log that the feed does not need to show. */
private val HIDDEN_DATA = setOf("group", "notify", "share", "version")

private fun ActivityPage.toDto() = EventPageDto(items.map { it.toDto() }, next?.let(::encodeKey), unread)

private fun encodeKey(k: ActivityKey) =
    Base64.getUrlEncoder().withoutPadding().encodeToString("${k.at.toEpochMilli()}\u0000${k.id}".toByteArray())

private fun decodeKey(raw: String): ActivityKey {
    val parts = runCatching { String(Base64.getUrlDecoder().decode(raw)).split('\u0000') }.getOrNull()
    val ms = parts?.getOrNull(0)?.toLongOrNull()
    val id = parts?.getOrNull(1)?.takeIf { it.isNotEmpty() }
    if (parts == null || parts.size != 2 || ms == null || id == null) {
        throw ValidationException(listOf(FieldError("cursor", "request.cursor.invalid")))
    }
    return ActivityKey(java.time.Instant.ofEpochMilli(ms), id)
}

private const val DEFAULT_LIMIT = 30

private fun filterOf(raw: String?): ActivityFilter =
    when (raw) {
        null, "everyone" -> ActivityFilter.EVERYONE
        "me" -> ActivityFilter.ME
        "team" -> ActivityFilter.TEAM
        "clients" -> ActivityFilter.CLIENTS
        else -> throw ValidationException(listOf(FieldError("actor", "request.actor.invalid")))
    }

fun Route.activityRoutes(
    authn: Authn,
    activity: ActivityService,
) {
    get("/activity") { respondFeed(authn, activity, null) }
    get("/shoots/{shootId}/activity") {
        respondFeed(authn, activity, ShootId(uuidOr404(call.parameters["shootId"], "shoot.not_found")))
    }
    post("/activity/read") {
        activity.markRead(authn.actor(call))
        call.respond(HttpStatusCode.NoContent)
    }
}

private suspend fun io.ktor.server.routing.RoutingContext.respondFeed(
    authn: Authn,
    activity: ActivityService,
    shootId: ShootId?,
) {
    val actor = authn.actor(call)
    val q = call.request.queryParameters
    val limit = q.intParam("limit", 1..app.shootbox.application.ActivityService.MAX_LIMIT) ?: DEFAULT_LIMIT
    val page = activity.list(actor, shootId, filterOf(q["actor"]), q["cursor"]?.let(::decodeKey), limit)
    call.response.headers.append("Cache-Control", "no-store")
    call.respond(page.toDto())
}
