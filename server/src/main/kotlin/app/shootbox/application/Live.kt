// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.AssetId
import app.shootbox.domain.OrgId
import app.shootbox.domain.ShootId
import java.time.Clock
import java.time.Duration
import java.util.UUID

/** Port: tells everybody who is listening what just happened. One process only. */
interface LiveEvents {
    fun publish(row: ActivityRow)

    /** Calls [listener] for every event of the shoot, on the thread that publishes it. Close it to stop. */
    fun subscribe(
        shootId: ShootId,
        listener: (ActivityRow) -> Unit,
    ): AutoCloseable

    /** The shoots among [shootIds] that somebody follows right now. */
    fun watched(shootIds: Collection<ShootId>): Set<ShootId>
}

/** Writes to the audit log and tells the listeners about it. */
class PublishingAuditLog(
    private val delegate: AuditLog,
    private val live: LiveEvents,
) : AuditLog {
    override fun record(entry: AuditEntry) {
        delegate.record(entry)
        if (entry.shootId == null || ActivityService.typeOf(entry.action) == null) return
        live.publish(
            ActivityRow(
                entry.id,
                entry.shootId,
                null,
                entry.assetId?.let(::AssetId),
                entry.actor,
                entry.actorId,
                entry.actorKind ?: ActorKind.SYSTEM,
                entry.action,
                entry.data,
                entry.at,
            ),
        )
    }
}

/**
 * Live events of one shoot for pages that stay open. A team member gets everything. A client gets the news meant for
 * clients, the same as in the feed. A reconnecting reader says the last event they saw and gets what they missed.
 */
class LiveService(
    private val activity: ActivityRepository,
    private val live: LiveEvents,
    assets: AssetRepository,
    shoots: ShootRepository,
    /** How often a quiet connection gets a sign of life, so proxies keep it open. */
    val heartbeat: Duration = Duration.ofSeconds(HEARTBEAT_SECONDS),
    private val viewers: ViewerRegistry? = null,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val gate = AccessGate(assets, shoots)

    fun open(
        actor: Actor,
        shootId: ShootId,
        lastEventId: String?,
        sink: (ActivityRow) -> Unit,
    ): AutoCloseable {
        val access = gate.shoot(actor, shootId)
        val self = viewerOf(actor, access).id
        val allowed: (ActivityRow) -> Boolean =
            if (access.guest == null) {
                // nobody needs to be told that they came in themselves
                {
                    ActivityService.typeOf(it.action) != null &&
                        !(it.action == ActivityService.PRESENCE_CHANGED && it.actorId == self)
                }
            } else {
                ActivityService::guestSees
            }
        val delivered = LinkedHashSet<String>()

        // Deliver each event once, even when it is both in the replay and in the live stream.
        val once: (ActivityRow) -> Unit = { row ->
            val fresh =
                synchronized(delivered) {
                    val added = delivered.add(row.id)
                    if (delivered.size > REMEMBER) delivered.remove(delivered.first())
                    added
                }
            if (fresh && allowed(row)) sink(row)
        }
        val subscription = live.subscribe(shootId, once)
        replay(access.orgId, shootId, lastEventId, allowed, once)
        val registry = viewers ?: return subscription
        val viewer = viewerOf(actor, access)
        val entry = registry.enter(shootId, viewer)
        announce(shootId, viewer)
        return AutoCloseable {
            subscription.close()
            entry.close()
            announce(shootId, viewer)
        }
    }

    private fun viewerOf(
        actor: Actor,
        access: Access,
    ) = when (actor) {
        is Actor.Staff -> Viewer(actor.principal.user.id.value, access.name, ActorKind.TEAM)
        is Actor.Guest -> Viewer(actor.guest.sessionId, access.name, ActorKind.CLIENT)
    }

    /** Tells the team that somebody came or went, so open pages ask again who is there. */
    private fun announce(
        shootId: ShootId,
        viewer: Viewer,
    ) = live.publish(
        ActivityRow(
            "presence-${UUID.randomUUID()}",
            shootId,
            null,
            null,
            viewer.name,
            viewer.id,
            viewer.kind,
            ActivityService.PRESENCE_CHANGED,
            emptyMap(),
            clock.instant(),
        ),
    )

    private fun replay(
        orgId: OrgId,
        shootId: ShootId,
        lastEventId: String?,
        allowed: (ActivityRow) -> Boolean,
        deliver: (ActivityRow) -> Unit,
    ) {
        val last = lastEventId?.let { activity.find(orgId, it) }?.takeIf { it.shootId == shootId } ?: return
        val query =
            ActivityQuery(
                orgId,
                ActivityService.TEAM_ACTIONS + ActivityService.LIVE_ONLY.keys,
                setOf(shootId),
                since = last.at.minusMillis(1),
                limit = REPLAY_MAX,
            )
        activity
            .events(query)
            .filter { it.at.isAfter(last.at) || (it.at == last.at && it.id > last.id) }
            .filter(allowed)
            .reversed()
            .forEach(deliver)
    }

    companion object {
        // Short enough to notice a reader who left within about two pings (the first write after a close still works).
        private const val HEARTBEAT_SECONDS = 10L
        private const val REPLAY_MAX = 200
        private const val REMEMBER = 500
    }
}
