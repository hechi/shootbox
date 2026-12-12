// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.events

import app.shootbox.application.ActivityRow
import app.shootbox.application.LiveEvents
import app.shootbox.domain.ShootId
import org.slf4j.LoggerFactory
import java.util.concurrent.CopyOnWriteArrayList

/** Listeners live in this process. With several instances, a shared bus (for example Redis) can take its place. */
class InMemoryLiveEvents : LiveEvents {
    private val log = LoggerFactory.getLogger(InMemoryLiveEvents::class.java)

    private class Listener(
        val shootId: ShootId,
        val call: (ActivityRow) -> Unit,
    )

    private val listeners = CopyOnWriteArrayList<Listener>()

    val listenerCount: Int get() = listeners.size

    override fun publish(row: ActivityRow) {
        val shootId = row.shootId ?: return
        for (l in listeners) {
            if (l.shootId != shootId) continue
            try {
                l.call(row)
            } catch (
                @Suppress("TooGenericExceptionCaught") e: Exception,
            ) {
                // One broken listener must not stop the others or the request that caused the event.
                log.warn("A live listener failed", e)
            }
        }
    }

    override fun watched(shootIds: Collection<ShootId>): Set<ShootId> {
        val wanted = shootIds.toSet()
        return listeners.mapNotNullTo(HashSet()) { l -> l.shootId.takeIf { it in wanted } }
    }

    override fun subscribe(
        shootId: ShootId,
        listener: (ActivityRow) -> Unit,
    ): AutoCloseable {
        val l = Listener(shootId, listener)
        listeners += l
        return AutoCloseable { listeners -= l }
    }
}
