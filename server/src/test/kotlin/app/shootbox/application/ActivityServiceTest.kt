// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.ApiScope
import app.shootbox.domain.AssetId
import app.shootbox.domain.OrgId
import app.shootbox.domain.ReviewTools
import app.shootbox.domain.Role
import app.shootbox.domain.ShareRole
import app.shootbox.domain.ShootId
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Duration
import java.time.Instant

class ActivityServiceTest {
    private val clock = MutableClock()
    private val repo = FakeActivity()
    private val service = ActivityService(repo, clock)
    private val org = OrgId("org-1")
    private val shoot1 = ShootId("s1")
    private val shoot2 = ShootId("s2")
    private val t0 = clock.now
    private var n = 0

    private val han =
        Actor.Staff(
            Principal(testUser(Role.OWNER, id = "han", name = "Han Solo").copy(createdAt = t0.minusSeconds(86_400))),
        )
    private val rey =
        Actor.Staff(
            Principal(
                testUser(Role.COLLABORATOR, id = "rey", name = "Rey P.").copy(createdAt = t0.minusSeconds(86_400)),
            ),
        )

    private fun add(
        action: String,
        who: String,
        kind: ActorKind,
        minutesAgo: Long,
        shoot: ShootId = shoot1,
        group: String? = null,
        asset: String? = null,
        extra: Map<String, String> = emptyMap(),
        actorId: String? = who.lowercase(),
        orgId: OrgId = org,
    ): ActivityRow {
        val row =
            ActivityRow(
                "e%03d".format(++n),
                shoot,
                "Shoot ${shoot.value}",
                asset?.let(::AssetId),
                who,
                actorId,
                kind,
                action,
                (group?.let { mapOf("group" to it) } ?: emptyMap()) + extra,
                t0.minusSeconds(minutesAgo * 60),
            )
        repo.add(orgId, row)
        return row
    }

    private fun list(
        actor: Actor = han,
        filter: ActivityFilter = ActivityFilter.EVERYONE,
        shoot: ShootId? = null,
        limit: Int = 30,
        after: ActivityKey? = null,
    ) = service.list(actor, shoot, filter, after, limit)

    @Test
    fun `entries come newest first with the shoot name and kind`() {
        val a = add("comment.created", "Lando C.", ActorKind.CLIENT, 14, asset = "a1")
        val b = add("guest.joined", "Naboo", ActorKind.CLIENT, 60)
        val page = list()
        page.items.map { it.latest.id } shouldBe listOf(a.id, b.id)
        page.items
            .first()
            .latest.shootName shouldBe "Shoot s1"
        page.next shouldBe null
        page.items.first().count shouldBe 1
        page.items.first().assetId shouldBe AssetId("a1")
    }

    @Test
    fun `the same kind of mark by one person close in time is one entry with a count`() {
        add("review.changed", "Leia O.", ActorKind.CLIENT, 1, group = "label:green", asset = "a1")
        add("review.changed", "Leia O.", ActorKind.CLIENT, 2, group = "label:green", asset = "a2")
        add("review.changed", "Leia O.", ActorKind.CLIENT, 3, group = "label:green", asset = "a3")
        add("review.changed", "Leia O.", ActorKind.CLIENT, 4, group = "label:red", asset = "a4")
        add("review.changed", "Leia O.", ActorKind.CLIENT, 5, group = "label:green", asset = "a5")
        val items = list().items
        items.map { it.count } shouldBe listOf(3, 1, 1)
        items.first().assetId shouldBe null
        items[1].assetId shouldBe AssetId("a4")
    }

    @Test
    fun `entries are not merged across people, shoots, kinds or long pauses`() {
        add("comment.created", "Leia O.", ActorKind.CLIENT, 1)
        add("comment.created", "Lando C.", ActorKind.CLIENT, 2)
        add("comment.created", "Lando C.", ActorKind.CLIENT, 3, shoot = shoot2)
        add("annotation.created", "Lando C.", ActorKind.CLIENT, 4, shoot = shoot2)
        add("annotation.created", "Lando C.", ActorKind.CLIENT, 5, shoot = shoot2)
        add("annotation.created", "Lando C.", ActorKind.CLIENT, 60, shoot = shoot2)
        list().items.map { it.count } shouldBe listOf(1, 1, 1, 2, 1)
    }

    @Test
    fun `an upload of many files is one line`() {
        repeat(40) { add("asset.uploaded", "Rey P.", ActorKind.TEAM, 0, asset = "a$it") }
        val items = list().items
        items.size shouldBe 1
        items.single().count shouldBe 40
    }

    @Test
    fun `filters pick me, the team or the clients`() {
        add("comment.created", "Han Solo", ActorKind.TEAM, 1, actorId = "han")
        add("comment.created", "Rey P.", ActorKind.TEAM, 2, actorId = "rey")
        add("comment.created", "Leia O.", ActorKind.CLIENT, 3, actorId = "g1")
        list(filter = ActivityFilter.ME).items.map { it.latest.actor } shouldBe listOf("Han Solo")
        list(filter = ActivityFilter.TEAM).items.map { it.latest.actor } shouldBe listOf("Han Solo", "Rey P.")
        list(filter = ActivityFilter.CLIENTS).items.map { it.latest.actor } shouldBe listOf("Leia O.")
        list(filter = ActivityFilter.EVERYONE).items.size shouldBe 3
    }

    @Test
    fun `only the news the feed knows about is listed and only for the organization and shoot asked for`() {
        add("comment.created", "Leia O.", ActorKind.CLIENT, 1)
        add("auth.login", "Han Solo", ActorKind.TEAM, 2)
        add("comment.edited", "Leia O.", ActorKind.CLIENT, 3)
        add("asset.processed", "system", ActorKind.SYSTEM, 4, actorId = null)
        add("comment.created", "Spy", ActorKind.CLIENT, 5, orgId = OrgId("org-2"))
        add("comment.created", "Boba", ActorKind.CLIENT, 6, shoot = shoot2)
        list().items.map { it.latest.actor } shouldBe listOf("Leia O.", "Boba")
        list(shoot = shoot2).items.map { it.latest.actor } shouldBe listOf("Boba")
    }

    @Test
    fun `a key limited to some shoots only sees those, and asking for another is not found`() {
        add("comment.created", "Leia O.", ActorKind.CLIENT, 1)
        add("comment.created", "Boba", ActorKind.CLIENT, 2, shoot = shoot2)
        val limited = Actor.Staff(Principal(testUser(), setOf(ApiScope.READ), setOf(shoot2)))
        list(limited).items.map { it.latest.actor } shouldBe listOf("Boba")
        assertThrows<AppException> { list(limited, shoot = shoot1) }.kind shouldBe FailureKind.NOT_FOUND
    }

    @Test
    fun `clients in the user role see nothing`() {
        assertThrows<AppException> { list(Actor.Staff(Principal(testUser(Role.CLIENT, id = "c")))) }.kind shouldBe
            FailureKind.FORBIDDEN
    }

    @Test
    fun `unread counts entries after the last read that others made, and marking read clears it`() {
        add("comment.created", "Leia O.", ActorKind.CLIENT, 30)
        add("comment.created", "Han Solo", ActorKind.TEAM, 20, actorId = "han")
        add("review.changed", "Lando C.", ActorKind.CLIENT, 10, group = "stars")
        add("review.changed", "Lando C.", ActorKind.CLIENT, 9, group = "stars")
        val before = list()
        before.unread shouldBe 2
        before.items.map { it.read } shouldBe listOf(false, true, false) // the second one is mine
        service.markRead(han)
        list().unread shouldBe 0
        list().items.all { it.read } shouldBe true
        add("comment.created", "Leia O.", ActorKind.CLIENT, 0, actorId = "g1")
        clock.advance(Duration.ofMinutes(1))
        list().unread shouldBe 0 // it happened before the minute passed: it was read
        clock.advance(Duration.ofMinutes(1))
        val fresh =
            ActivityRow(
                "late",
                shoot1,
                "S",
                null,
                "Leia O.",
                "g1",
                ActorKind.CLIENT,
                "comment.created",
                emptyMap(),
                clock.now,
            )
        repo.add(org, fresh)
        list().unread shouldBe 1
        list().items.first().read shouldBe false
        // another person has their own place
        (list(rey).unread > 0) shouldBe true
    }

    @Test
    fun `a new account does not start with the whole history unread`() {
        add("comment.created", "Leia O.", ActorKind.CLIENT, 60 * 24 * 3)
        list().unread shouldBe 0
        list().items.single().read shouldBe true
    }

    @Test
    fun `pages continue after the last group and never split a group`() {
        repeat(5) {
            add("review.changed", "Leia O.", ActorKind.CLIENT, it.toLong(), group = "stars", asset = "a$it")
        } // one group
        add("comment.created", "Lando C.", ActorKind.CLIENT, 20)
        add("comment.created", "Lando C.", ActorKind.CLIENT, 40)
        add("comment.created", "Lando C.", ActorKind.CLIENT, 60)
        val first = list(limit = 2)
        first.items.map { it.count } shouldBe listOf(5, 1)
        first.next shouldBe
            first.items
                .last()
                .latest
                .let { ActivityKey(it.at, it.id) }
        val second = list(limit = 2, after = first.next)
        second.items.map { it.count } shouldBe listOf(1, 1)
        second.next shouldBe null
        val all = (first.items + second.items).map { it.latest.id }
        all.size shouldBe all.toSet().size
    }

    @Test
    fun `long feeds are read in batches until a page is full`() {
        repeat(450) { add("comment.created", "Person ${it % 2}", ActorKind.CLIENT, it.toLong() * 15) }
        val page = list(limit = 5)
        page.items.size shouldBe 5
        (repo.queries > 1) shouldBe true
        list(limit = 100).items.size shouldBe 100
    }

    // ---- guests ----

    private fun guest(
        id: String = "g1",
        shoot: ShootId = shoot1,
        since: Instant = t0.minusSeconds(3600),
    ) = Actor.Guest(GuestPrincipal(id, "share", shoot, org, "Leia O.", ShareRole.CLIENT, ReviewTools(), since))

    @Test
    fun `a guest only gets new revisions the photographer told clients about`() {
        add("revision.created", "Han Solo", ActorKind.TEAM, 5, extra = mapOf("notify" to "true", "revision" to "2"))
        add("revision.created", "Han Solo", ActorKind.TEAM, 6, extra = mapOf("notify" to "false"))
        add("comment.created", "Han Solo", ActorKind.TEAM, 7)
        add("revision.created", "Han Solo", ActorKind.TEAM, 8, shoot = shoot2, extra = mapOf("notify" to "true"))
        add("revision.created", "Rey", ActorKind.CLIENT, 9, extra = mapOf("notify" to "true"))
        val page = list(guest())
        page.items.size shouldBe 1
        page.items
            .single()
            .latest.data["revision"] shouldBe "2"
        page.unread shouldBe 1
        assertThrows<AppException> { list(guest(), shoot = shoot2) }.kind shouldBe FailureKind.NOT_FOUND
        list(guest(), shoot = shoot1).items.size shouldBe 1
    }

    @Test
    fun `a guest has their own read place and starts from when they joined`() {
        add("revision.created", "Han Solo", ActorKind.TEAM, 120, actorId = "han", extra = mapOf("notify" to "true"))
        add("revision.created", "Han Solo", ActorKind.TEAM, 5, actorId = "han", extra = mapOf("notify" to "true"))
        list(guest(since = t0.minusSeconds(3600))).unread shouldBe 1
        list(guest(id = "g2", since = t0.minusSeconds(3 * 3600))).unread shouldBe 2
        service.markRead(guest())
        list(guest()).unread shouldBe 0
        list(guest(id = "g2", since = t0.minusSeconds(3 * 3600))).unread shouldBe 2
        list(han).unread shouldBe 0 // staff are another reader
    }
}
