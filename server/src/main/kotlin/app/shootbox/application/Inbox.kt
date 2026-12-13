// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.AssetId
import app.shootbox.domain.OrgId
import app.shootbox.domain.Policy
import app.shootbox.domain.ShootId
import java.time.Clock
import java.time.Instant
import java.time.temporal.ChronoUnit

enum class InboxKind { COMMENT, SELECTION }

/** A client comment that nobody has resolved. */
data class InboxComment(
    val id: String,
    val assetId: AssetId,
    val assetName: String,
    val shootId: ShootId,
    val shootName: String,
    val author: String,
    val text: String,
    val at: Instant,
)

/** A selection that a client sent and nobody has dealt with. */
data class InboxSelection(
    val id: String,
    val shootId: ShootId,
    val shootName: String,
    val client: String,
    /** What the client's marks are stored under, to open the shoot with their files only. */
    val clientId: String?,
    val files: Int,
    val at: Instant,
)

interface InboxRepository {
    /** Newest first. [shootIds] null means every shoot of the organization. */
    fun openComments(
        orgId: OrgId,
        shootIds: Set<ShootId>?,
        limit: Int,
    ): List<InboxComment>

    fun countOpenComments(
        orgId: OrgId,
        shootIds: Set<ShootId>?,
    ): Int

    /** Newest first. */
    fun openSelections(
        orgId: OrgId,
        shootIds: Set<ShootId>?,
        limit: Int,
    ): List<InboxSelection>

    fun countOpenSelections(
        orgId: OrgId,
        shootIds: Set<ShootId>?,
    ): Int

    /** Marks the selection done. Doing it twice is fine. */
    fun finish(
        orgId: OrgId,
        shootIds: Set<ShootId>?,
        entryId: String,
        userId: String,
        at: Instant,
    ): Finished
}

enum class Finished { NOT_FOUND, DONE, ALREADY }

data class InboxItem(
    val id: String,
    val kind: InboxKind,
    val actor: String,
    val shootId: ShootId,
    val shootName: String,
    val assetId: AssetId?,
    val assetName: String?,
    val text: String?,
    val files: Int?,
    val at: Instant,
    val clientId: String? = null,
)

data class Inbox(
    val items: List<InboxItem>,
    val comments: Int,
    val selections: Int,
)

/** What needs the team's answer: open client comments and selections nobody has dealt with. */
class InboxService(
    private val inbox: InboxRepository,
    private val audit: AuditLog,
    private val ids: IdGenerator,
    private val clock: Clock,
) {
    private fun now() = clock.instant().truncatedTo(ChronoUnit.MILLIS)

    private fun shootsOf(p: Principal): Set<ShootId>? {
        if (!Policy.canViewShoots(p.user.role)) forbidden()
        return p.shootIds?.takeIf { it.isNotEmpty() }
    }

    fun list(
        p: Principal,
        kind: InboxKind?,
        limit: Int,
    ): Inbox {
        val org = p.user.orgId
        val only = shootsOf(p)
        val max = limit.coerceIn(1, MAX_LIMIT)
        val comments =
            if (kind == InboxKind.SELECTION) {
                emptyList()
            } else {
                inbox.openComments(org, only, max).map { it.toItem() }
            }
        val selections =
            if (kind == InboxKind.COMMENT) {
                emptyList()
            } else {
                inbox.openSelections(org, only, max).map { it.toItem() }
            }
        val items = (comments + selections).sortedByDescending { it.at }.take(max)
        return Inbox(items, inbox.countOpenComments(org, only), inbox.countOpenSelections(org, only))
    }

    /** Takes a selection out of the inbox. Comments leave it when they are resolved. */
    fun finish(
        p: Principal,
        entryId: String,
    ) {
        val only = shootsOf(p)
        val at = now()
        when (inbox.finish(p.user.orgId, only, entryId, p.user.id.value, at)) {
            Finished.NOT_FOUND -> notFound("inbox.entry_not_found")
            Finished.ALREADY -> return
            Finished.DONE -> Unit
        }
        audit.record(
            AuditEntry(
                ids.newId(),
                p.user.orgId,
                null,
                p.actor,
                "inbox.selection_done",
                mapOf("entry" to entryId),
                at,
                p.user.id.value,
                ActorKind.TEAM,
            ),
        )
    }

    private fun InboxComment.toItem() =
        InboxItem(id, InboxKind.COMMENT, author, shootId, shootName, assetId, assetName, text, null, at)

    private fun InboxSelection.toItem() =
        InboxItem(id, InboxKind.SELECTION, client, shootId, shootName, null, null, null, files, at, clientId)

    companion object {
        const val MAX_LIMIT = 200
    }
}
