// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.persistence

import app.shootbox.application.AuditEntry
import app.shootbox.application.PageKey
import app.shootbox.application.ShootFilter
import app.shootbox.application.StoredSession
import app.shootbox.domain.OrgId
import app.shootbox.domain.Organization
import app.shootbox.domain.ReviewTools
import app.shootbox.domain.Role
import app.shootbox.domain.Shoot
import app.shootbox.domain.ShootId
import app.shootbox.domain.ShootMode
import app.shootbox.domain.ShootStatus
import app.shootbox.domain.User
import app.shootbox.domain.UserId
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.time.Instant

/** The same suite runs against SQLite, MariaDB and PostgreSQL. */
class RepositoryTest {
    private val t0 = Instant.parse("2026-12-01T10:00:00Z")
    private val org1 = OrgId("00000000-0000-4000-8000-000000000001")
    private val org2 = OrgId("00000000-0000-4000-8000-000000000002")

    private class Ctx(
        val p: Persistence,
    ) {
        val users = ExposedUserRepository(p.db)
        val sessions = ExposedSessionRepository(p.db)
        val shoots = ExposedShootRepository(p.db)
        val audit = ExposedAuditLog(p.db)
    }

    private fun withDb(
        kind: DbKind,
        block: Ctx.() -> Unit,
    ) {
        Databases.fresh(kind).use { p ->
            Ctx(p).apply {
                users.createOrganization(Organization(org1, "Rebel Photo", t0))
                users.createOrganization(Organization(org2, "Other Org", t0))
                block()
            }
        }
    }

    private fun user(
        id: String = "00000000-0000-4000-8000-0000000000a1",
        email: String = "han@rebels.example",
    ) = User(UserId(id), org1, email, "Han Solo", Role.OWNER, "en", false, t0)

    private var seq = 0

    private fun shoot(
        name: String = "Summer campaign",
        org: OrgId = org1,
        createdAt: Instant = t0.plusSeconds(seq.toLong()),
        status: ShootStatus = ShootStatus.DRAFT,
        mode: ShootMode = ShootMode.COLLABORATION,
        client: String? = "Tatooine Sports",
        tags: List<String> = listOf("summer"),
        id: String = "00000000-0000-4000-8000-%012d".format(1000 + seq++),
    ) = Shoot(ShootId(id), org, name, client, mode, status, null, ReviewTools(), tags, createdAt, createdAt)

    // ---- users ----

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `user round trip`(kind: DbKind) =
        withDb(kind) {
            users.create(user(), "hash-1")
            users.count() shouldBe 1
            val c = users.findByEmail("han@rebels.example")!!
            c.user shouldBe user()
            c.passwordHash shouldBe "hash-1"
            users.findById(UserId("00000000-0000-4000-8000-0000000000a1")) shouldBe user()
            users.findByEmail("nobody@rebels.example") shouldBe null
            users.findById(UserId("missing")) shouldBe null
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `a user without a password is stored with a null hash`(kind: DbKind) =
        withDb(kind) {
            users.create(user(), null)
            users.findByEmail("han@rebels.example")!!.passwordHash shouldBe null
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `emails are unique`(kind: DbKind) =
        withDb(kind) {
            users.create(user(), "h")
            shouldThrow<Exception> { users.create(user(id = "00000000-0000-4000-8000-0000000000a2"), "h") }
        }

    // ---- sessions ----

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `session create, find, delete`(kind: DbKind) =
        withDb(kind) {
            users.create(user(), "h")
            val s = StoredSession("a".repeat(64), user().id, t0.plusSeconds(3600))
            sessions.create(s, t0)
            sessions.find(s.tokenHash) shouldBe s
            sessions.delete(s.tokenHash)
            sessions.find(s.tokenHash) shouldBe null
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `expired sessions are removed`(kind: DbKind) =
        withDb(kind) {
            users.create(user(), "h")
            sessions.create(StoredSession("a".repeat(64), user().id, t0.plusSeconds(10)), t0)
            sessions.create(StoredSession("b".repeat(64), user().id, t0.plusSeconds(100)), t0)
            sessions.deleteExpired(t0.plusSeconds(50)) shouldBe 1
            sessions.find("a".repeat(64)) shouldBe null
            sessions.find("b".repeat(64))?.tokenHash shouldBe "b".repeat(64)
        }

    // ---- audit ----

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `audit entries are stored`(kind: DbKind) =
        withDb(kind) {
            audit.record(
                AuditEntry(
                    "00000000-0000-4000-8000-0000000000e1",
                    org1,
                    null,
                    "Han Solo",
                    "auth.login",
                    mapOf(
                        "k" to "v",
                    ),
                    t0,
                ),
            )
            val row = transaction(p.db) { AuditLogs.selectAll().single() }
            row[AuditLogs.action] shouldBe "auth.login"
            row[AuditLogs.actor] shouldBe "Han Solo"
            row[AuditLogs.data] shouldBe """{"k":"v"}"""
            row[AuditLogs.at] shouldBe t0.toEpochMilli()
        }

    // ---- shoots ----

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `shoot round trip keeps every field`(kind: DbKind) =
        withDb(kind) {
            val s =
                shoot(name = "Grüße & \"Quotes\" 日本語 \uD83D\uDE80", tags = listOf("a", "b c"))
                    .copy(
                        tools = ReviewTools(stars = false, clientUploads = true),
                        coverAssetId = "00000000-0000-4000-8000-0000000000c1",
                    )
            shoots.create(s)
            val v = shoots.find(org1, s.id)!!
            v.shoot shouldBe s
            v.assetCount shouldBe 0
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `find is scoped to the organization`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            shoots.create(s)
            shoots.find(org2, s.id) shouldBe null
            shoots.list(org2, ShootFilter(), null, 10).items shouldBe emptyList()
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `update persists changes and ignores other organizations`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            shoots.create(s)
            val changed =
                s.copy(
                    name = "Autumn",
                    status = ShootStatus.PRESENTING,
                    tags = listOf("x"),
                    updatedAt = t0.plusSeconds(99),
                )
            shoots.update(changed.copy(orgId = org2, name = "Hijack"))
            shoots.find(org1, s.id)!!.shoot shouldBe s
            shoots.update(changed)
            shoots.find(org1, s.id)!!.shoot shouldBe changed
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `list is newest first and pages through a cursor without gaps or repeats`(kind: DbKind) =
        withDb(kind) {
            val all = (1..5).map { shoot(name = "S$it", createdAt = t0.plusSeconds(it.toLong())) }
            // two shoots with the same timestamp: the id breaks the tie
            val tie1 = shoot(name = "T1", createdAt = t0.plusSeconds(10), id = "00000000-0000-4000-8000-000000000a01")
            val tie2 = shoot(name = "T2", createdAt = t0.plusSeconds(10), id = "00000000-0000-4000-8000-000000000a02")
            (all + tie1 + tie2).shuffled().forEach(shoots::create)

            val seen = mutableListOf<String>()
            var key: PageKey? = null
            do {
                val page = shoots.list(org1, ShootFilter(), key, 3)
                seen += page.items.map { it.shoot.name }
                key = page.next
            } while (key != null)
            seen shouldContainExactly listOf("T2", "T1", "S5", "S4", "S3", "S2", "S1")
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `archived shoots are hidden unless asked for`(kind: DbKind) =
        withDb(kind) {
            shoots.create(shoot(name = "Live"))
            shoots.create(shoot(name = "Old", status = ShootStatus.ARCHIVED))
            shoots.list(org1, ShootFilter(), null, 10).items.map { it.shoot.name } shouldContainExactly listOf("Live")
            shoots
                .list(
                    org1,
                    ShootFilter(status = ShootStatus.ARCHIVED),
                    null,
                    10,
                ).items
                .map { it.shoot.name } shouldContainExactly
                listOf("Old")
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `filter by mode`(kind: DbKind) =
        withDb(kind) {
            shoots.create(shoot(name = "C", mode = ShootMode.COLLABORATION))
            shoots.create(shoot(name = "P", mode = ShootMode.PRESENTATION))
            shoots
                .list(
                    org1,
                    ShootFilter(mode = ShootMode.PRESENTATION),
                    null,
                    10,
                ).items
                .map { it.shoot.name } shouldContainExactly
                listOf("P")
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `search matches name, client and tags case-insensitively`(kind: DbKind) =
        withDb(kind) {
            shoots.create(shoot(name = "Hartmann Wedding", client = null, tags = emptyList()))
            shoots.create(shoot(name = "Lookbook", client = "Naboo Couture", tags = emptyList()))
            shoots.create(shoot(name = "Food", client = null, tags = listOf("Street-Food")))

            fun find(q: String) = shoots.list(org1, ShootFilter(query = q), null, 10).items.map { it.shoot.name }
            find("wedding") shouldContainExactly listOf("Hartmann Wedding")
            find("NABOO") shouldContainExactly listOf("Lookbook")
            find("street") shouldContainExactly listOf("Food")
            find("zzz") shouldContainExactly emptyList()
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `search treats percent, underscore and bang literally`(kind: DbKind) =
        withDb(kind) {
            shoots.create(shoot(name = "100% sure", client = null, tags = emptyList()))
            shoots.create(shoot(name = "plain", client = null, tags = emptyList()))
            shoots.create(shoot(name = "a_b", client = null, tags = emptyList()))
            shoots.create(shoot(name = "axb", client = null, tags = emptyList()))
            shoots.create(shoot(name = "wow!", client = null, tags = emptyList()))

            fun find(q: String) =
                shoots
                    .list(org1, ShootFilter(query = q), null, 10)
                    .items
                    .map { it.shoot.name }
                    .sorted()
            find("%") shouldContainExactly listOf("100% sure")
            find("a_b") shouldContainExactly listOf("a_b")
            find("!") shouldContainExactly listOf("wow!")
        }

    private fun Ctx.asset(
        shootId: ShootId,
        n: Int,
    ): String {
        val id = "00000000-0000-4000-8000-%012d".format(5000 + n)
        transaction(p.db) {
            Assets.insert {
                it[Assets.id] = id
                it[Assets.shootId] = shootId.value
                it[kind] = "photo"
                it[filename] = "IMG_$n.jpg"
                it[state] = "ready"
                it[currentRevision] = 1
                it[createdAt] = t0.toEpochMilli()
            }
        }
        return id
    }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `asset counts are per shoot`(kind: DbKind) =
        withDb(kind) {
            val a = shoot(name = "A")
            val b = shoot(name = "B")
            shoots.create(a)
            shoots.create(b)
            repeat(3) { asset(a.id, it) }
            asset(b.id, 10)
            shoots.find(org1, a.id)!!.assetCount shouldBe 3
            shoots.list(org1, ShootFilter(), null, 10).items.associate { it.shoot.name to it.assetCount } shouldBe
                mapOf("A" to 3L, "B" to 1L)
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `purge removes the shoot, its assets and review states and nothing else`(kind: DbKind) =
        withDb(kind) {
            users.create(user(), "h")
            val a = shoot(name = "A")
            val b = shoot(name = "B")
            shoots.create(a)
            shoots.create(b)
            val assetA = asset(a.id, 1)
            val assetB = asset(b.id, 2)
            transaction(p.db) {
                for (asset in listOf(assetA, assetB)) {
                    ReviewStates.insert {
                        it[assetId] = asset
                        it[actorId] = user().id.value
                        it[stars] = 3
                        it[liked] = true
                        it[version] = 1
                        it[updatedAt] = t0.toEpochMilli()
                        it[updatedBy] = "Han Solo"
                    }
                }
            }
            shoots.purge(org2, a.id) // wrong org: nothing happens
            shoots.find(org1, a.id) shouldNotBe null
            shoots.purge(org1, a.id)
            shoots.find(org1, a.id) shouldBe null
            shoots.find(org1, b.id)!!.assetCount shouldBe 1
            transaction(p.db) {
                Assets.selectAll().count() shouldBe 1
                ReviewStates.selectAll().count() shouldBe 1
            }
        }
}

private infix fun Any?.shouldNotBe(other: Any?) {
    (this != other) shouldBe true
}
