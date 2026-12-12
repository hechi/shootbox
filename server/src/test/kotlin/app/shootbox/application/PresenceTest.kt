// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.adapters.outbound.events.InMemoryLiveEvents
import app.shootbox.domain.OrgId
import app.shootbox.domain.ShootId
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.Instant

class PresenceTest {
    private val clock = MutableClock()
    private val activity = FakeActivity()
    private val bus = InMemoryLiveEvents()
    private val presence = Presence(activity, bus, clock)
    private val org = OrgId("org-1")
    private val a = ShootId("a")
    private val b = ShootId("b")
    private val c = ShootId("c")
    private var n = 0

    private fun did(
        shoot: ShootId,
        action: String = "comment.created",
        kind: ActorKind = ActorKind.CLIENT,
        minutesAgo: Long = 1,
        orgId: OrgId = org,
    ) = activity.add(
        orgId,
        ActivityRow("e${++n}", shoot, null, null, "Someone", "u", kind, action, emptyMap(), ago(minutesAgo)),
    )

    private fun ago(minutes: Long): Instant = clock.now.minusSeconds(minutes * 60)

    @Test
    fun `nobody is in a quiet shoot`() {
        presence.liveShoots(org, listOf(a, b)) shouldBe emptySet()
        presence.liveShoots(org, emptyList()) shouldBe emptySet()
    }

    @Test
    fun `a shoot is live while somebody follows its live updates`() {
        val open = bus.subscribe(a) {}
        presence.liveShoots(org, listOf(a, b)) shouldBe setOf(a)
        open.close()
        presence.liveShoots(org, listOf(a, b)) shouldBe emptySet()
    }

    @Test
    fun `a shoot is live for five minutes after a client or team member did something`() {
        did(a, kind = ActorKind.CLIENT, minutesAgo = 1)
        did(b, "guest.joined", kind = ActorKind.CLIENT, minutesAgo = 4)
        did(c, "asset.uploaded", kind = ActorKind.TEAM, minutesAgo = 6)
        presence.liveShoots(org, listOf(a, b, c)) shouldBe setOf(a, b)
        clock.now = clock.now.plusSeconds(3 * 60)
        presence.liveShoots(org, listOf(a, b, c)) shouldBe setOf(a)
    }

    @Test
    fun `the system, entries outside the feed and other organizations do not count`() {
        did(a, "asset.processed", kind = ActorKind.TEAM)
        did(b, kind = ActorKind.SYSTEM)
        did(c, orgId = OrgId("org-2"))
        did(c, "auth.login", kind = ActorKind.TEAM)
        presence.liveShoots(org, listOf(a, b, c)) shouldBe emptySet()
    }

    @Test
    fun `only the asked shoots are looked at`() {
        did(a)
        bus.subscribe(b) {}
        presence.liveShoots(org, listOf(c)) shouldBe emptySet()
    }

    @Test
    fun `watched shoots are not looked up again in the log`() {
        bus.subscribe(a) {}
        val before = activity.rows.size
        presence.liveShoots(org, listOf(a)) shouldBe setOf(a)
        activity.rows.size shouldBe before
    }
}
