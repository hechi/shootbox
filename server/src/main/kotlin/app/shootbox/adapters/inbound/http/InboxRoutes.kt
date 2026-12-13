// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import app.shootbox.application.Inbox
import app.shootbox.application.InboxItem
import app.shootbox.application.InboxService
import app.shootbox.domain.ApiScope
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.serialization.Serializable

@Serializable
data class InboxItemDto(
    val id: String,
    val kind: String,
    val actor: String,
    val shootId: String,
    val shootName: String,
    val assetId: String? = null,
    val assetName: String? = null,
    val text: String? = null,
    val files: Int? = null,
    val at: String,
    val clientId: String? = null,
)

@Serializable
data class InboxCountsDto(
    val all: Int,
    val comments: Int,
    val selections: Int,
)

@Serializable
data class InboxDto(
    val items: List<InboxItemDto>,
    val counts: InboxCountsDto,
)

private fun InboxItem.toDto() =
    InboxItemDto(
        id,
        kind.name.lowercase(),
        actor,
        shootId.value,
        shootName,
        assetId?.value,
        assetName,
        text,
        files,
        at.toString(),
        clientId,
    )

private fun Inbox.toDto() =
    InboxDto(
        items.map {
            it.toDto()
        },
        InboxCountsDto(comments + selections, comments, selections),
    )

private const val DEFAULT_LIMIT = 100

fun Route.inboxRoutes(
    authn: Authn,
    inbox: InboxService,
) {
    get("/inbox") {
        val p = authn.principal(call)
        val q = call.request.queryParameters
        val kind = q.enumParam<app.shootbox.application.InboxKind>("kind")
        val limit = q.intParam("limit", 1..InboxService.MAX_LIMIT) ?: DEFAULT_LIMIT
        call.response.header("Cache-Control", "no-store")
        call.respond(inbox.list(p, kind, limit).toDto())
    }
    post("/inbox/{entryId}/done") {
        val id = uuidOr404(call.parameters["entryId"], "inbox.entry_not_found")
        inbox.finish(authn.principal(call, setOf(ApiScope.WRITE)), id)
        call.respond(HttpStatusCode.NoContent)
    }
}
