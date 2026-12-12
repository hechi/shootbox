// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.events

import app.shootbox.application.Viewer
import app.shootbox.application.ViewerRegistry
import app.shootbox.domain.ShootId
import java.util.concurrent.CopyOnWriteArrayList

/** Viewers of this process. With several instances it must be shared, as the live event bus. */
class InMemoryViewers : ViewerRegistry {
    private class Entry(
        val shootId: ShootId,
        val viewer: Viewer,
    )

    private val entries = CopyOnWriteArrayList<Entry>()

    override fun enter(
        shootId: ShootId,
        viewer: Viewer,
    ): AutoCloseable {
        val e = Entry(shootId, viewer)
        entries += e
        return AutoCloseable { entries -= e }
    }

    override fun viewers(shootId: ShootId): List<Viewer> =
        entries
            .filter { it.shootId == shootId }
            .map { it.viewer }
            .distinctBy { it.id }
}
