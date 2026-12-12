// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.ShootId

/** Somebody who has the live updates of a shoot open. [id] is internal: a guest's is their session. */
data class Viewer(
    val id: String,
    val name: String,
    val kind: ActorKind,
)

/** Who has which shoot open right now. Kept by the process, like the live event bus. */
interface ViewerRegistry {
    /** Counts [viewer] in until the result is closed. One person may be in several times (several tabs). */
    fun enter(
        shootId: ShootId,
        viewer: Viewer,
    ): AutoCloseable

    /** Each person once, in the order they came in. */
    fun viewers(shootId: ShootId): List<Viewer>
}

/** Who else is looking at a shoot, for the team: "Leia O. is viewing now". */
class ViewerService(
    private val registry: ViewerRegistry,
    assets: AssetRepository,
    shoots: ShootRepository,
) {
    private val gate = AccessGate(assets, shoots)

    fun list(
        p: Principal,
        shootId: ShootId,
    ): List<Viewer> {
        gate.shoot(Actor.Staff(p), shootId)
        return registry.viewers(shootId).filter { it.id != p.user.id.value }
    }
}
