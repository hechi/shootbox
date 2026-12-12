// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.OrgId
import app.shootbox.domain.ShootId
import java.time.Clock
import java.time.Duration

/**
 * Which shoots somebody is in right now: a team member or a client has the live updates of the shoot open, or did
 * something there a short while ago. Things the system did on its own (such as finishing a picture) do not count.
 */
class Presence(
    private val activity: ActivityRepository,
    private val live: LiveEvents,
    private val clock: Clock,
    private val window: Duration = WINDOW,
) {
    fun liveShoots(
        orgId: OrgId,
        shootIds: Collection<ShootId>,
    ): Set<ShootId> {
        if (shootIds.isEmpty()) return emptySet()
        val watched = live.watched(shootIds)
        val rest = shootIds.toSet() - watched
        if (rest.isEmpty()) return watched
        val recent =
            activity.shootsWith(
                ActivityQuery(
                    orgId = orgId,
                    actions = ActivityService.TEAM_ACTIONS,
                    shootIds = rest,
                    kinds = setOf(ActorKind.TEAM, ActorKind.CLIENT),
                    since = clock.instant().minus(window),
                    limit = 1,
                ),
            )
        return watched + recent
    }

    companion object {
        val WINDOW: Duration = Duration.ofMinutes(5)
    }
}
