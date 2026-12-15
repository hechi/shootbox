// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.AssetId
import app.shootbox.domain.OrgId
import app.shootbox.domain.Policy
import app.shootbox.domain.ShootId
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit

/** One thing that happened, read from the audit log. */
data class ActivityRow(
    val id: String,
    val shootId: ShootId?,
    val shootName: String?,
    val assetId: AssetId?,
    val actor: String,
    val actorId: String?,
    val actorKind: ActorKind,
    val action: String,
    val data: Map<String, String>,
    val at: Instant,
)

data class ActivityKey(
    val at: Instant,
    val id: String,
)

data class ActivityQuery(
    val orgId: OrgId,
    val actions: Set<String>,
    /** Only these shoots. Null means all shoots of the organization. */
    val shootIds: Set<ShootId>? = null,
    val kinds: Set<ActorKind>? = null,
    /** Only things done by this actor. */
    val actorId: String? = null,
    /** Leave out things done by this actor, such as the reader's own. */
    val exceptActorId: String? = null,
    /** Only things after this moment. */
    val since: Instant? = null,
    /** Continue after this entry of a previous page. */
    val after: ActivityKey? = null,
    val limit: Int,
)

interface ActivityRepository {
    /** Newest first. */
    fun events(query: ActivityQuery): List<ActivityRow>

    /** The shoots that have an entry the query matches. The limit of the query is not used. */
    fun shootsWith(query: ActivityQuery): Set<ShootId>

    fun find(
        orgId: OrgId,
        id: String,
    ): ActivityRow?

    fun readAt(readerId: String): Instant?

    fun markRead(
        readerId: String,
        at: Instant,
    )
}

enum class ActivityFilter { EVERYONE, ME, TEAM, CLIENTS }

/** Several things of one kind by one person in a row, shown as one line: "tagged 3 photos green". */
data class ActivityItem(
    val latest: ActivityRow,
    val count: Int,
    val assetId: AssetId?,
    val read: Boolean,
)

data class ActivityPage(
    val items: List<ActivityItem>,
    val next: ActivityKey?,
    /** Items not read yet, not counting the reader's own. */
    val unread: Int,
)

/**
 * The activity feed. Team members see everything in their organization. A guest sees the news meant for them: new
 * revisions that the photographer wants clients to hear about. Where each reader stopped reading is kept per reader.
 */
class ActivityService(
    private val activity: ActivityRepository,
    private val clock: Clock,
) {
    private fun now() = clock.instant().truncatedTo(ChronoUnit.MILLIS)

    /** What a reader may see and where they stopped reading. */
    private data class Scope(
        val orgId: OrgId,
        val shootIds: Set<ShootId>?,
        val actions: Set<String>,
        val kinds: Set<ActorKind>?,
        val readerId: String,
        val joinedAt: Instant,
        val keep: (ActivityRow) -> Boolean,
    )

    private fun scope(
        actor: Actor,
        shootId: ShootId?,
    ): Scope =
        when (actor) {
            is Actor.Staff -> {
                val p = actor.principal
                if (!Policy.canViewShoots(p.user.role)) forbidden()
                if (shootId != null && !p.allowsShoot(shootId)) notFound("shoot.not_found")
                val only = shootId?.let { setOf(it) } ?: p.shootIds?.takeIf { it.isNotEmpty() }
                Scope(p.user.orgId, only, TEAM_ACTIONS, null, p.user.id.value, p.user.createdAt) { true }
            }
            is Actor.Guest -> {
                val g = actor.guest
                if (shootId != null && shootId != g.shootId) notFound("shoot.not_found")
                Scope(
                    g.orgId,
                    setOf(g.shootId),
                    GUEST_ACTIONS,
                    setOf(ActorKind.TEAM),
                    g.sessionId,
                    g.since,
                    ::guestSees,
                )
            }
        }

    fun list(
        actor: Actor,
        shootId: ShootId?,
        filter: ActivityFilter,
        after: ActivityKey?,
        limit: Int,
    ): ActivityPage {
        val s = scope(actor, shootId)
        val readAt = activity.readAt(s.readerId) ?: s.joinedAt
        val base =
            ActivityQuery(
                s.orgId,
                s.actions,
                s.shootIds,
                kinds = filterKinds(s, filter),
                actorId = if (filter == ActivityFilter.ME && actor is Actor.Staff) s.readerId else null,
                limit = BATCH,
            )
        val (groups, next) = collect(base, s, after, limit.coerceIn(1, MAX_LIMIT))
        return ActivityPage(groups.map { it.toItem(readAt, s.readerId) }, next, unread(base, s, readAt))
    }

    private fun filterKinds(
        s: Scope,
        filter: ActivityFilter,
    ): Set<ActorKind>? =
        when (filter) {
            ActivityFilter.TEAM -> setOf(ActorKind.TEAM)
            ActivityFilter.CLIENTS -> setOf(ActorKind.CLIENT)
            else -> s.kinds
        }

    /** Reads raw entries until there are enough groups, or the entries run out. */
    private fun collect(
        base: ActivityQuery,
        s: Scope,
        after: ActivityKey?,
        limit: Int,
    ): Pair<List<List<ActivityRow>>, ActivityKey?> {
        val rows = mutableListOf<ActivityRow>()
        var cursor = after
        var exhausted = false
        var groups: List<List<ActivityRow>> = emptyList()
        while (!exhausted && groups.size <= limit && rows.size < MAX_ROWS) {
            val fetched = activity.events(base.copy(after = cursor))
            rows += fetched.filter(s.keep)
            exhausted = fetched.size < BATCH
            cursor = fetched.lastOrNull()?.let { ActivityKey(it.at, it.id) } ?: break
            groups = group(rows)
        }
        if (groups.size <= limit) return groups to null
        val shown = groups.take(limit)
        return shown to shown.last().last().let { ActivityKey(it.at, it.id) }
    }

    private fun unread(
        base: ActivityQuery,
        s: Scope,
        readAt: Instant,
    ): Int {
        val rows =
            activity
                .events(
                    base.copy(
                        kinds = s.kinds,
                        actorId = null,
                        exceptActorId = s.readerId,
                        since = readAt,
                        limit = MAX_UNREAD,
                    ),
                ).filter(s.keep)
        return group(rows).size
    }

    /** Marks everything read up to now. */
    fun markRead(actor: Actor) {
        val s = scope(actor, null)
        activity.markRead(s.readerId, now())
    }

    private fun List<ActivityRow>.toItem(
        readAt: Instant,
        me: String,
    ): ActivityItem {
        val newest = first()
        val sameAsset = map { it.assetId }.distinct().singleOrNull()
        val read = all { it.at <= readAt || it.actorId == me }
        return ActivityItem(newest, size, sameAsset, read)
    }

    companion object {
        /** audit action to the event type clients see. */
        val TYPES =
            mapOf(
                "guest.joined" to "gallery.visited",
                "asset.uploaded" to "asset.uploaded",
                "asset.downloaded" to "asset.downloaded",
                "shoot.downloaded" to "shoot.downloaded",
                "review.changed" to "review.changed",
                "comment.created" to "comment.created",
                "annotation.created" to "annotation.created",
                "revision.created" to "revision.created",
                "revision.approved" to "revision.approved",
                "revision.approval_withdrawn" to "revision.approval_withdrawn",
                "share.created" to "share.created",
                "share.revoked" to "share.revoked",
                "selection.sent" to "selection.sent",
            )

        /** Things that are announced live but are too small for the feed. */
        val LIVE_ONLY =
            mapOf(
                "asset.processed" to "asset.processed",
                // a file was renamed, got a caption or tags, or was removed: open galleries of the team load again
                "asset.updated" to "asset.updated",
                "asset.deleted" to "asset.deleted",
                PRESENCE_CHANGED to PRESENCE_CHANGED,
            )
        val TEAM_ACTIONS = TYPES.keys

        /** Somebody opened or closed the shoot. Only sent live, to the team, and never stored. */
        const val PRESENCE_CHANGED = "presence.changed"
        val GUEST_ACTIONS = setOf("revision.created")

        fun typeOf(action: String): String? = TYPES[action] ?: LIVE_ONLY[action]

        /**
         * What a client is told: a new revision that the photographer announced to clients, and, live only, that a
         * new version they may see is ready, so their page can show it.
         */
        fun guestSees(row: ActivityRow) =
            (row.action in GUEST_ACTIONS && row.actorKind == ActorKind.TEAM && row.data["notify"] == "true") ||
                (row.action == "asset.processed" && row.data["forClients"] == "true")

        private val GROUP_WINDOW = Duration.ofMinutes(10)
        const val MAX_LIMIT = 100
        private const val BATCH = 200
        private const val MAX_ROWS = 2000
        private const val MAX_UNREAD = 1000

        /** Entries that follow each other, come from the same person, are of one kind and are close in time. */
        fun group(rows: List<ActivityRow>): List<List<ActivityRow>> {
            val groups = mutableListOf<MutableList<ActivityRow>>()
            for (row in rows) {
                val open = groups.lastOrNull()
                if (open != null && sameKind(open.last(), row)) open += row else groups += mutableListOf(row)
            }
            return groups
        }

        private fun sameKind(
            earlier: ActivityRow,
            row: ActivityRow,
        ) = earlier.action == row.action &&
            earlier.shootId == row.shootId &&
            (earlier.actorId ?: earlier.actor) == (row.actorId ?: row.actor) &&
            earlier.data["group"] == row.data["group"] &&
            Duration.between(row.at, earlier.at) <= GROUP_WINDOW
    }
}
