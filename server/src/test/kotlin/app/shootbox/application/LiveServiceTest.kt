// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.adapters.outbound.events.InMemoryLiveEvents
import app.shootbox.domain.OrgId
import app.shootbox.domain.ReviewTools
import app.shootbox.domain.Role
import app.shootbox.domain.ShareRole
import app.shootbox.domain.Shoot
import app.shootbox.domain.ShootId
import app.shootbox.domain.ShootMode
import app.shootbox.domain.ShootStatus
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Instant

class LiveServiceTest {
    private val clock = MutableClock()
    private val activity = FakeActivity()
    private val bus = InMemoryLiveEvents()
    private val shoots = FakeShoots()
    private val assets = FakeAssets()
    private val service = LiveService(activity, bus, assets, shoots)
    private val org = OrgId("org-1")
    private val shootId = ShootId("s1")
    private val other = ShootId("s2")
    private val han = Actor.Staff(Principal(testUser(Role.OWNER)))
    private var n = 0

    init {
        listOf(shootId, other).forEach {
            shoots.create(
                Shoot(
                    it,
                    org,
                    "S",
                    null,
                    ShootMode.COLLABORATION,
                    ShootStatus.COLLABORATING,
                    null,
                    createdAt = clock.now,
                    updatedAt = clock.now,
                ),
            )
        }
    }

    private fun row(
        action: String,
        shoot: ShootId = shootId,
        kind: ActorKind = ActorKind.TEAM,
        at: Instant? = null,
        data: Map<String, String> = emptyMap(),
    ): ActivityRow {
        n++
        return ActivityRow(
            "e%03d".format(n),
            shoot,
            null,
            null,
            "Someone",
            "u",
            kind,
            action,
            data,
            at ?: clock.now.plusSeconds(n.toLong()),
        )
    }

    private fun stored(vararg rows: ActivityRow) = rows.forEach { activity.add(org, it) }

    private fun guest(shoot: ShootId = shootId) =
        Actor.Guest(GuestPrincipal("g1", "share", shoot, org, "Leia O.", ShareRole.CLIENT, ReviewTools(), clock.now))

    private fun collect(
        actor: Actor = han,
        last: String? = null,
        shoot: ShootId = shootId,
    ): Pair<MutableList<ActivityRow>, AutoCloseable> {
        val got = mutableListOf<ActivityRow>()
        return got to service.open(actor, shoot, last) { got += it }
    }

    @Test
    fun `team members get the events of their shoot, including processed files`() {
        val (got, sub) = collect()
        bus.publish(row("comment.created"))
        bus.publish(row("asset.processed", kind = ActorKind.SYSTEM))
        bus.publish(row("comment.created", shoot = other))
        bus.publish(row("auth.login"))
        got.map { it.action } shouldBe listOf("comment.created", "asset.processed")
        sub.close()
        bus.publish(row("comment.created"))
        got.size shouldBe 2
        bus.listenerCount shouldBe 0
    }

    @Test
    fun `team members hear about renamed and removed files, clients do not`() {
        val (team, _) = collect()
        val (client, _) = collect(guest())
        bus.publish(row("asset.updated"))
        bus.publish(row("asset.deleted"))
        team.map { it.action } shouldBe listOf("asset.updated", "asset.deleted")
        client shouldBe emptyList()
    }

    @Test
    fun `a client only gets the announced revisions of the team`() {
        val (got, _) = collect(guest())
        bus.publish(row("comment.created"))
        bus.publish(row("revision.created", data = mapOf("notify" to "false")))
        bus.publish(row("revision.created", kind = ActorKind.CLIENT, data = mapOf("notify" to "true")))
        bus.publish(row("revision.created", data = mapOf("notify" to "true")))
        bus.publish(row("asset.processed", kind = ActorKind.SYSTEM))
        got.size shouldBe 1
        got.single().data["notify"] shouldBe "true"
    }

    @Test
    fun `access is checked first`() {
        assertThrows<AppException> { collect(guest(other)) }.kind shouldBe FailureKind.NOT_FOUND
        assertThrows<AppException> {
            collect(Actor.Staff(Principal(testUser(Role.OWNER, org = "org-2", id = "x"))))
        }.kind shouldBe
            FailureKind.NOT_FOUND
        assertThrows<AppException> { collect(Actor.Staff(Principal(testUser(Role.CLIENT, id = "c")))) }.kind shouldBe
            FailureKind.FORBIDDEN
        bus.listenerCount shouldBe 0
    }

    @Test
    fun `after the last seen event comes what was missed, oldest first, and then the live ones`() {
        val a = row("comment.created")
        val b = row("review.changed")
        val c = row("asset.uploaded")
        val d = row("comment.created", shoot = other)
        val e = row("auth.login")
        stored(a, b, c, d, e)
        val (got, _) = collect(last = a.id)
        got.map { it.id } shouldBe listOf(b.id, c.id)
        val f = row("comment.created")
        activity.add(org, f)
        bus.publish(f)
        got.map { it.id } shouldBe listOf(b.id, c.id, f.id)
    }

    @Test
    fun `an event that is both missed and live arrives once`() {
        val a = row("comment.created")
        val b = row("comment.created")
        stored(a, b)
        val got = mutableListOf<ActivityRow>()
        val duplicate = bus // the live one comes in while the replay runs
        service.open(han, shootId, a.id) {
            got += it
            duplicate.publish(b)
        }
        got.map { it.id } shouldBe listOf(b.id)
    }

    @Test
    fun `events with the same second are ordered by id and not lost`() {
        val t = clock.now.plusSeconds(100)
        val a = row("comment.created", at = t)
        val b = row("comment.created", at = t)
        val c = row("comment.created", at = t)
        stored(c, a, b)
        val (got, _) = collect(last = a.id)
        got.map { it.id } shouldBe listOf(b.id, c.id)
    }

    @Test
    fun `an unknown id, or one of another shoot or organization, replays nothing`() {
        val mine = row("comment.created", shoot = other)
        stored(row("comment.created"), mine)
        collect(last = "unknown").first.size shouldBe 0
        collect(last = mine.id).first.size shouldBe 0
        collect(last = "").first.size shouldBe 0
    }

    @Test
    fun `a client is replayed only what was meant for them`() {
        val a = row("revision.created", data = mapOf("notify" to "true"))
        val b = row("comment.created")
        val c = row("revision.created", data = mapOf("notify" to "true"))
        val quiet = row("revision.created", data = mapOf("notify" to "false"))
        stored(a, b, quiet, c)
        collect(guest(), last = a.id).first.map { it.id } shouldBe listOf(c.id)
    }

    @Test
    fun `the audit log tells listeners about what it recorded`() {
        val written = mutableListOf<AuditEntry>()
        val log =
            PublishingAuditLog(
                object : AuditLog {
                    override fun record(entry: AuditEntry) {
                        written += entry
                    }
                },
                bus,
            )
        val (got, _) = collect()

        fun entry(
            action: String,
            shoot: ShootId?,
        ) = AuditEntry(
            "id-${++n}",
            org,
            shoot,
            "Han Solo",
            action,
            mapOf("asset" to "IMG.jpg"),
            clock.now,
            "u1",
            ActorKind.TEAM,
            "a1",
        )
        log.record(entry("comment.created", shootId))
        log.record(entry("comment.created", null))
        log.record(entry("auth.login", shootId))
        log.record(entry("asset.processed", shootId).copy(actorKind = null))
        written.size shouldBe 4
        got.map { it.action } shouldBe listOf("comment.created", "asset.processed")
        got.first().let {
            it.actor shouldBe "Han Solo"
            it.actorId shouldBe "u1"
            it.assetId?.value shouldBe "a1"
            it.data["asset"] shouldBe "IMG.jpg"
        }
        got.last().actorKind shouldBe ActorKind.SYSTEM
    }

    @Test
    fun `a failing listener does not stop the others`() {
        bus.subscribe(shootId) { error("broken page") }
        val (got, _) = collect()
        bus.publish(row("comment.created"))
        got.size shouldBe 1
    }

    @Test
    fun `an open stream counts its reader as a viewer and the team hears who comes and goes`() {
        val registry =
            app.shootbox.adapters.outbound.events
                .InMemoryViewers()
        val withViewers = LiveService(activity, bus, assets, shoots, viewers = registry, clock = clock)
        val teamGot = mutableListOf<ActivityRow>()
        val guestGot = mutableListOf<ActivityRow>()
        val team = withViewers.open(han, shootId, null) { teamGot += it }
        // nobody is told about themselves
        teamGot shouldBe emptyList()
        val g = withViewers.open(guest(), shootId, null) { guestGot += it }
        registry.viewers(shootId).map { it.name to it.kind } shouldBe
            listOf(han.principal.user.displayName to ActorKind.TEAM, "Leia O." to ActorKind.CLIENT)
        teamGot.last().actor shouldBe "Leia O."
        g.close()
        registry.viewers(shootId).map { it.name } shouldBe listOf(han.principal.user.displayName)
        teamGot.count { it.action == ActivityService.PRESENCE_CHANGED } shouldBe 2
        // a client is not told who else is there
        guestGot.none { it.action == ActivityService.PRESENCE_CHANGED } shouldBe true
        team.close()
        registry.viewers(shootId) shouldBe emptyList()
        bus.listenerCount shouldBe 0
    }
}
