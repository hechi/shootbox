// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.persistence

import app.shootbox.application.AssetFilter
import app.shootbox.application.AssetPageKey
import app.shootbox.application.AssetSort
import app.shootbox.application.AuditEntry
import app.shootbox.application.PageKey
import app.shootbox.application.ShootFilter
import app.shootbox.application.StoredSession
import app.shootbox.application.Upload
import app.shootbox.application.UploadPart
import app.shootbox.application.UploadState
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
        val keys = ExposedApiKeyRepository(p.db)
        val assets = ExposedAssetRepository(p.db)
        val uploads = ExposedUploadRepository(p.db)
        val renditions = ExposedRenditionRepository(p.db)
        val jobs = ExposedJobQueue(p.db)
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

    // ---- api keys ----

    private fun key(
        id: String = "00000000-0000-4000-8000-0000000000k1".replace("k", "b"),
        scopes: Set<app.shootbox.domain.ApiScope> =
            setOf(app.shootbox.domain.ApiScope.READ, app.shootbox.domain.ApiScope.LABELS),
        shootIds: Set<ShootId> = emptySet(),
    ) = app.shootbox.application.ApiKey(id, user().id, "cli", "sbk_abcdefgh", scopes, shootIds, t0)

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `api key round trip with scopes and shoot limits`(kind: DbKind) =
        withDb(kind) {
            users.create(user(), "h")
            val s = shoot()
            shoots.create(s)
            val k = key(shootIds = setOf(s.id))
            keys.create(k, "h".repeat(64))
            keys.findActiveByHash("h".repeat(64)) shouldBe k
            keys.listActive(user().id) shouldContainExactly listOf(k)
            keys.findActiveByHash("x".repeat(64)) shouldBe null
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `touch and revoke`(kind: DbKind) =
        withDb(kind) {
            users.create(user(), "h")
            keys.create(key(), "h".repeat(64))
            keys.touch(key().id, t0.plusSeconds(5))
            keys.findActiveByHash("h".repeat(64))!!.lastUsedAt shouldBe t0.plusSeconds(5)
            keys.revoke(key().id, UserId("someone-else"), t0) shouldBe false
            keys.revoke(key().id, user().id, t0.plusSeconds(9)) shouldBe true
            keys.revoke(key().id, user().id, t0.plusSeconds(10)) shouldBe false
            keys.findActiveByHash("h".repeat(64)) shouldBe null
            keys.listActive(user().id) shouldContainExactly emptyList()
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `list can be limited to given shoot ids`(kind: DbKind) =
        withDb(kind) {
            val a = shoot(name = "A")
            val b = shoot(name = "B")
            shoots.create(a)
            shoots.create(b)
            shoots
                .list(
                    org1,
                    ShootFilter(ids = setOf(a.id.value)),
                    null,
                    10,
                ).items
                .map { it.shoot.name } shouldContainExactly
                listOf("A")
        }

    // ---- assets and uploads ----

    private fun newAsset(
        shootId: ShootId,
        n: Int,
        name: String = "IMG_%04d.jpg".format(n),
        kind: app.shootbox.domain.AssetKind = app.shootbox.domain.AssetKind.PHOTO,
        at: Instant = t0.plusSeconds(n.toLong()),
    ) = app.shootbox.domain.Asset(
        id = app.shootbox.domain.AssetId("00000000-0000-4000-8000-%012d".format(7000 + n)),
        shootId = shootId,
        kind = kind,
        filename = name,
        state = app.shootbox.domain.AssetState.READY,
        mimeType = "image/jpeg",
        size = 1234,
        width = 600,
        height = 400,
        durationMs = null,
        colorProfile = "sRGB IEC61966-2.1",
        capturedAt = t0,
        currentRevision = 1,
        originalKey = "originals/x/y/1",
        sha256 = "a".repeat(64),
        createdBy = "Han Solo",
        createdAt = at,
    )

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `asset round trip and update`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            shoots.create(s)
            val a = newAsset(s.id, 1)
            assets.create(a)
            assets.find(s.id, a.id) shouldBe a
            assets.find(ShootId("other"), a.id) shouldBe null
            val changed =
                a.copy(
                    state = app.shootbox.domain.AssetState.FAILED,
                    width = 10,
                    colorProfile = null,
                    capturedAt = null,
                )
            assets.update(changed)
            assets.find(s.id, a.id) shouldBe changed
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `findForOrg only returns assets of that organization`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            shoots.create(s)
            val a = newAsset(s.id, 1)
            assets.create(a)
            assets.findForOrg(org1, a.id) shouldBe a
            assets.findForOrg(org2, a.id) shouldBe null
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `assets list by name or date with a cursor and a kind filter`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            shoots.create(s)
            (1..5).shuffled().forEach { assets.create(newAsset(s.id, it)) }
            assets.create(newAsset(s.id, 6, name = "CLIP_1.mp4", kind = app.shootbox.domain.AssetKind.VIDEO))

            fun walk(f: AssetFilter): List<String> {
                val seen = mutableListOf<String>()
                var key: AssetPageKey? = null
                do {
                    val page = assets.list(s.id, f, key, 2)
                    seen += page.items.map { it.filename }
                    key = page.next
                } while (key != null)
                return seen
            }
            walk(AssetFilter()) shouldContainExactly
                listOf("CLIP_1.mp4", "IMG_0001.jpg", "IMG_0002.jpg", "IMG_0003.jpg", "IMG_0004.jpg", "IMG_0005.jpg")
            walk(AssetFilter(sort = AssetSort.DATE)) shouldContainExactly
                listOf("CLIP_1.mp4", "IMG_0005.jpg", "IMG_0004.jpg", "IMG_0003.jpg", "IMG_0002.jpg", "IMG_0001.jpg")
            walk(AssetFilter(kind = app.shootbox.domain.AssetKind.VIDEO)) shouldContainExactly listOf("CLIP_1.mp4")
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `upload parts are saved, overwritten and listed in order`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            shoots.create(s)
            val a = newAsset(s.id, 1)
            assets.create(a)
            val u =
                Upload(
                    "00000000-0000-4000-8000-0000000000d1",
                    a.id,
                    s.id,
                    300,
                    100,
                    "b".repeat(64),
                    UploadState.OPEN,
                    t0,
                )
            uploads.create(u)
            uploads.find(u.id) shouldBe u
            uploads.savePart(u.id, UploadPart(3, 100, "c".repeat(64)))
            uploads.savePart(u.id, UploadPart(1, 100, "d".repeat(64)))
            uploads.savePart(u.id, UploadPart(1, 100, "e".repeat(64)))
            uploads.parts(u.id) shouldContainExactly
                listOf(UploadPart(1, 100, "e".repeat(64)), UploadPart(3, 100, "c".repeat(64)))
            uploads.setState(u.id, UploadState.COMPLETED, t0.plusSeconds(5))
            uploads.find(u.id)!!.state shouldBe UploadState.COMPLETED
            uploads.find("missing") shouldBe null
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `deleting an asset removes its uploads and parts`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            shoots.create(s)
            val a = newAsset(s.id, 1)
            assets.create(a)
            val u = Upload("00000000-0000-4000-8000-0000000000d1", a.id, s.id, 100, 100, null, UploadState.OPEN, t0)
            uploads.create(u)
            uploads.savePart(u.id, UploadPart(1, 100, "c".repeat(64)))
            assets.delete(a.id)
            assets.find(s.id, a.id) shouldBe null
            uploads.find(u.id) shouldBe null
            uploads.parts(u.id) shouldBe emptyList()
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `purging a shoot also removes uploads and parts`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            shoots.create(s)
            val a = newAsset(s.id, 1)
            assets.create(a)
            val u = Upload("00000000-0000-4000-8000-0000000000d1", a.id, s.id, 100, 100, null, UploadState.OPEN, t0)
            uploads.create(u)
            uploads.savePart(u.id, UploadPart(1, 100, "c".repeat(64)))
            shoots.purge(org1, s.id)
            shoots.find(org1, s.id) shouldBe null
            uploads.find(u.id) shouldBe null
        }

    // ---- renditions and jobs ----

    private fun rendition(
        a: app.shootbox.domain.Asset,
        kind: app.shootbox.application.RenditionKind,
        profile: String? = "sRGB IEC61966-2.1",
        revision: Int = 1,
    ) = app.shootbox.application.Rendition(
        a.id,
        revision,
        kind,
        "renditions/x/${a.id.value}/$revision/${kind.wire}.jpg",
        400,
        267,
        "image/jpeg",
        1234,
        profile,
    )

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `renditions are replaced as a set and found by kind`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            shoots.create(s)
            val a = newAsset(s.id, 1)
            assets.create(a)
            val k = app.shootbox.application.RenditionKind.entries
            renditions.replace(a.id, 1, listOf(rendition(a, k[0]), rendition(a, k[1], profile = null)), t0)
            renditions.list(a.id, 1).map { it.kind.wire } shouldContainExactly listOf("preview", "thumb")
            renditions.find(a.id, 1, k[0]) shouldBe rendition(a, k[0])
            renditions.find(a.id, 1, k[1])!!.colorProfile shouldBe null
            renditions.find(a.id, 1, k[2]) shouldBe null
            renditions.replace(a.id, 1, listOf(rendition(a, k[2])), t0)
            renditions.list(a.id, 1).map { it.kind } shouldContainExactly listOf(k[2])
            renditions.list(a.id, 2) shouldBe emptyList()
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `deleting an asset removes its renditions and jobs`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            shoots.create(s)
            val a = newAsset(s.id, 1)
            assets.create(a)
            renditions.replace(a.id, 1, listOf(rendition(a, app.shootbox.application.RenditionKind.THUMB)), t0)
            jobs.enqueue(a.id, t0)
            assets.delete(a.id)
            renditions.list(a.id, 1) shouldBe emptyList()
            jobs.claimNext(t0.plusSeconds(1)) shouldBe null
            shoots.purge(org1, s.id)
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `purging a shoot removes renditions and jobs`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            shoots.create(s)
            val a = newAsset(s.id, 1)
            assets.create(a)
            renditions.replace(a.id, 1, listOf(rendition(a, app.shootbox.application.RenditionKind.THUMB)), t0)
            jobs.enqueue(a.id, t0)
            shoots.purge(org1, s.id)
            shoots.find(org1, s.id) shouldBe null
            jobs.claimNext(t0.plusSeconds(1)) shouldBe null
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `jobs are claimed once, oldest first, and not before they are due`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            shoots.create(s)
            val a1 = newAsset(s.id, 1)
            val a2 = newAsset(s.id, 2)
            assets.create(a1)
            assets.create(a2)
            jobs.enqueue(a1.id, t0)
            jobs.enqueue(a2.id, t0.plusSeconds(5))
            jobs.claimNext(t0.minusSeconds(1)) shouldBe null
            val first = jobs.claimNext(t0.plusSeconds(10))!!
            first.assetId shouldBe a1.id
            val second = jobs.claimNext(t0.plusSeconds(10))!!
            second.assetId shouldBe a2.id
            jobs.claimNext(t0.plusSeconds(10)) shouldBe null
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `retry, fail, complete and recover`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            shoots.create(s)
            val a = newAsset(s.id, 1)
            assets.create(a)
            jobs.enqueue(a.id, t0)
            val j = jobs.claimNext(t0)!!
            j.attempts shouldBe 0
            jobs.retry(j.id, "boom", t0.plusSeconds(60), t0)
            jobs.claimNext(t0.plusSeconds(30)) shouldBe null
            val again = jobs.claimNext(t0.plusSeconds(61))!!
            again.id shouldBe j.id
            again.attempts shouldBe 1
            jobs.recoverRunning(t0.plusSeconds(70)) shouldBe 1
            val third = jobs.claimNext(t0.plusSeconds(71))!!
            jobs.fail(third.id, "gave up", t0.plusSeconds(72))
            jobs.claimNext(t0.plusSeconds(1000)) shouldBe null
            jobs.enqueue(a.id, t0.plusSeconds(80))
            jobs.complete(jobs.claimNext(t0.plusSeconds(81))!!.id, t0.plusSeconds(82))
            jobs.claimNext(t0.plusSeconds(1000)) shouldBe null
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `findById and orgOf`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            shoots.create(s)
            val a = newAsset(s.id, 1)
            assets.create(a)
            assets.findById(a.id) shouldBe a
            assets.findById(app.shootbox.domain.AssetId("missing")) shouldBe null
            shoots.orgOf(s.id) shouldBe org1
            shoots.orgOf(ShootId("missing")) shouldBe null
        }
}

private infix fun Any?.shouldNotBe(other: Any?) {
    (this != other) shouldBe true
}
