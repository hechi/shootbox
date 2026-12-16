// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.persistence

import app.shootbox.application.AssetFilter
import app.shootbox.application.AssetPageKey
import app.shootbox.application.AssetSort
import app.shootbox.application.AuditEntry
import app.shootbox.application.CollectionPhotoKey
import app.shootbox.application.Finished
import app.shootbox.application.PageKey
import app.shootbox.application.PhotoCollection
import app.shootbox.application.ShootFilter
import app.shootbox.application.StoredSession
import app.shootbox.application.Upload
import app.shootbox.application.UploadPart
import app.shootbox.application.UploadState
import app.shootbox.domain.Branding
import app.shootbox.domain.OrgId
import app.shootbox.domain.Organization
import app.shootbox.domain.ReviewTools
import app.shootbox.domain.Role
import app.shootbox.domain.Shoot
import app.shootbox.domain.ShootId
import app.shootbox.domain.ShootLook
import app.shootbox.domain.ShootMode
import app.shootbox.domain.ShootStatus
import app.shootbox.domain.Theme
import app.shootbox.domain.User
import app.shootbox.domain.UserAppearance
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
        val reviews = ExposedReviewRepository(p.db)
        val shares = ExposedShareRepository(p.db)
        val comments = ExposedCommentRepository(p.db)
        val annotations = ExposedAnnotationRepository(p.db)
        val revisions = ExposedRevisionRepository(p.db)
        val activity = ExposedActivityRepository(p.db)
        val storageUsage = ExposedStorageUsageRepository(p.db)
        val branding = ExposedBrandingRepository(p.db)
        val shootLooks = ExposedShootLookRepository(p.db)
        val userAppearance = ExposedUserAppearanceRepository(p.db)
        val members = ExposedMemberRepository(p.db)
        val invitations = ExposedInvitationRepository(p.db)
        val teamInvitations = ExposedTeamInvitationRepository(p.db)
        val inbox = ExposedInboxRepository(p.db)
        val collections = ExposedCollectionRepository(p.db)
        val collectionItems = ExposedCollectionItemRepository(p.db)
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
                    earlierVersionsVisible = false,
                    caption = "Golden hour, \"quoted\" and ünïcode",
                    tags = listOf("sky", "Sea, \"blue\"", "ü"),
                )
            assets.update(changed)
            assets.find(s.id, a.id) shouldBe changed
            assets.update(changed.copy(caption = null, tags = emptyList()))
            assets.find(s.id, a.id) shouldBe changed.copy(caption = null, tags = emptyList())
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `a new asset has no caption and no tags, and one made with them keeps them`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            shoots.create(s)
            val plain = newAsset(s.id, 1)
            val tagged = newAsset(s.id, 2).copy(caption = "Hello", tags = listOf("a", "b"))
            assets.create(plain)
            assets.create(tagged)
            assets.find(s.id, plain.id)!!.let {
                it.caption shouldBe null
                it.tags shouldBe emptyList()
            }
            assets.find(s.id, tagged.id) shouldBe tagged
            assets.list(s.id, AssetFilter(), null, 10).items.map { it.tags } shouldBe
                listOf(emptyList(), listOf("a", "b"))
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `assets are found by name in one shoot, whatever the case`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            shoots.create(s)
            val other = shoot().copy(id = ShootId("00000000-0000-4000-8000-0000000000aa"), name = "Other")
            shoots.create(other)
            val a = newAsset(s.id, 1, name = "Beach.JPG")
            val b = newAsset(s.id, 2, name = "Sea.jpg")
            val c = newAsset(other.id, 3, name = "Beach.jpg")
            listOf(a, b, c).forEach(assets::create)
            assets.findByFilename(s.id, "beach.jpg").map { it.id } shouldBe listOf(a.id)
            assets.findByFilename(s.id, "BEACH.JPG").map { it.id } shouldBe listOf(a.id)
            assets.findByFilename(other.id, "beach.jpg").map { it.id } shouldBe listOf(c.id)
            assets.findByFilename(s.id, "Beach").size shouldBe 0
            assets.findByFilename(s.id, "Be_ch.jpg").size shouldBe 0
            assets.findByFilename(s.id, "%.jpg").size shouldBe 0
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

    // ---- review states ----

    private fun rec(
        a: app.shootbox.domain.Asset,
        version: Long,
        stars: Int = 0,
        label: app.shootbox.domain.ColorLabel? = null,
        flag: app.shootbox.domain.Flag? = null,
        liked: Boolean = false,
        at: Instant = t0,
        labels: Set<app.shootbox.domain.ColorLabel> = emptySet(),
    ) = app.shootbox.application.ReviewRecord(
        a.id,
        app.shootbox.domain.ReviewState(
            app.shootbox.domain.Stars(stars),
            app.shootbox.domain.canonical(labels + listOfNotNull(label)),
            flag,
            liked,
            version,
        ),
        at,
        "Han Solo",
    )

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `review state round trip with compare and set`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            shoots.create(s)
            val a = newAsset(s.id, 1)
            assets.create(a)
            reviews.find(a.id, "team") shouldBe null

            val v1 = rec(a, 1, 4, app.shootbox.domain.ColorLabel.GREEN, app.shootbox.domain.Flag.MAYBE, true)
            reviews.save("team", v1, 0) shouldBe true
            reviews.find(a.id, "team") shouldBe v1
            reviews.save("team", rec(a, 1, 1), 0) shouldBe false // a first write when a row exists
            reviews.find(a.id, "team") shouldBe v1

            val v2 = rec(a, 2, 5, null, null, false, t0.plusSeconds(9))
            reviews.save("team", v2, 0) shouldBe false
            reviews.save("team", v2, 7) shouldBe false // wrong version
            reviews.save("team", v2, 1) shouldBe true
            reviews.find(a.id, "team") shouldBe v2
            reviews.save("team", rec(a, 3, 2), 1) shouldBe false // the old version again

            // another actor has its own row
            reviews.save("someone", rec(a, 1, 3), 0) shouldBe true
            reviews
                .find(a.id, "team")!!
                .state.stars.value shouldBe 5
            reviews
                .find(a.id, "someone")!!
                .state.stars.value shouldBe 3
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `of many simultaneous first writes exactly one wins`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            shoots.create(s)
            val a = newAsset(s.id, 1)
            assets.create(a)
            val pool =
                java.util.concurrent.Executors
                    .newFixedThreadPool(8)
            val start = java.util.concurrent.CountDownLatch(1)
            val results =
                (1..8).map { n ->
                    pool.submit<Boolean> {
                        start.await()
                        reviews.save("team", rec(a, 1, n % 5 + 1), 0)
                    }
                }
            start.countDown()
            results.map { it.get() }.count { it } shouldBe 1
            pool.shutdown()
            reviews.find(a.id, "team")!!.state.version shouldBe 1
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `changed since lists marked assets of one shoot with their effective state, filtered, oldest first`(
        kind: DbKind,
    ) = withDb(kind) {
        val s1 = shoot()
        val s2 = shoot()
        shoots.create(s1)
        shoots.create(s2)
        val a1 = newAsset(s1.id, 1)
        val a2 = newAsset(s1.id, 2)
        val a3 = newAsset(s1.id, 3)
        val a4 = newAsset(s1.id, 4)
        val other = newAsset(s2.id, 5)
        listOf(a1, a2, a3, a4, other).forEach { assets.create(it) }
        val red = app.shootbox.domain.ColorLabel.RED
        val yes = app.shootbox.domain.Flag.YES
        reviews.save("team", rec(a2, 1, 2, red, null, false, t0.plusSeconds(20)), 0)
        reviews.save("team", rec(a1, 3, 5, null, yes, false, t0.plusSeconds(10)), 0)
        reviews.save("team", rec(other, 1, 5, at = t0.plusSeconds(30)), 0)
        reviews.save(
            "guest-1",
            rec(a3, 1, 4, app.shootbox.domain.ColorLabel.GREEN, liked = true, at = t0.plusSeconds(30)),
            0,
        )
        reviews.save("guest-2", rec(a3, 1, 5, at = t0.plusSeconds(31)), 0)
        reviews.save("guest-1", rec(a2, 1, 5, liked = true, at = t0.plusSeconds(40)), 0) // the team's rating still wins
        val none = app.shootbox.application.ReviewPullFilter()

        fun names(
            since: Long? = null,
            f: app.shootbox.application.ReviewPullFilter = none,
        ) = reviews.changedSince(s1.id, since, f).map { it.filename }

        names() shouldContainExactly listOf(a1.filename, a3.filename, a2.filename)
        val byName = reviews.changedSince(s1.id, null, none).associateBy { it.filename }
        byName.getValue(a1.filename).let {
            it.contentHash shouldBe a1.sha256
            it.record.state shouldBe
                app.shootbox.domain.ReviewState(app.shootbox.domain.Stars(5), emptySet(), yes, false, 3)
            it.record.updatedBy shouldBe "Han Solo"
        }
        // only clients marked a3: their average (4.5 rounds up), their label, the team's version is 0
        byName.getValue(a3.filename).record.let {
            it.state shouldBe
                app.shootbox.domain.ReviewState(
                    app.shootbox.domain.Stars(5),
                    setOf(app.shootbox.domain.ColorLabel.GREEN),
                    null,
                    true,
                    0,
                )
            it.updatedAt shouldBe t0.plusSeconds(31)
        }
        // a2: the team's rating, and a like from a client that the team did not give
        byName.getValue(a2.filename).record.let {
            it.state shouldBe app.shootbox.domain.ReviewState(app.shootbox.domain.Stars(2), setOf(red), null, true, 1)
            it.updatedAt shouldBe t0.plusSeconds(40)
        }
        // the time is inclusive
        names(t0.plusSeconds(10).toEpochMilli()) shouldContainExactly listOf(a1.filename, a3.filename, a2.filename)
        names(t0.plusSeconds(11).toEpochMilli()) shouldContainExactly listOf(a3.filename, a2.filename)
        names(t0.plusSeconds(41).toEpochMilli()) shouldBe emptyList()
        names(f = app.shootbox.application.ReviewPullFilter(minStars = 5)) shouldContainExactly
            listOf(a1.filename, a3.filename)
        names(f = app.shootbox.application.ReviewPullFilter(labels = setOf(red))) shouldContainExactly
            listOf(a2.filename)
        names(f = app.shootbox.application.ReviewPullFilter(flag = yes)) shouldContainExactly listOf(a1.filename)
        names(
            f = app.shootbox.application.ReviewPullFilter(labels = setOf(app.shootbox.domain.ColorLabel.GREEN)),
        ) shouldContainExactly
            listOf(a3.filename)
    }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `the rollup follows every write, and rollups and picks can be read`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            shoots.create(s)
            val a = newAsset(s.id, 1)
            val b = newAsset(s.id, 2)
            listOf(a, b).forEach { assets.create(it) }
            reviews.rollups(listOf(a.id)) shouldBe emptyMap()

            reviews.save("guest-1", rec(a, 1, 4, liked = true, at = t0.plusSeconds(1)), 0)
            reviews.rollups(listOf(a.id, b.id)).keys shouldBe setOf(a.id)
            reviews.rollups(listOf(a.id)).getValue(a.id).let {
                it.stars shouldBe 4
                it.starsAverage shouldBe 4.0
                it.ratedBy shouldBe 1
                it.likes shouldBe 1
                it.updatedBy shouldBe "Han Solo"
            }
            reviews.save("guest-2", rec(a, 1, 3, at = t0.plusSeconds(2)), 0)
            reviews.rollups(listOf(a.id)).getValue(a.id).let {
                it.stars shouldBe 4 // 3.5 rounds up
                it.starsAverage shouldBe 3.5
                it.starsSum shouldBe 7
            }
            reviews.save("guest-1", rec(a, 2, 1, liked = false, at = t0.plusSeconds(3)), 1)
            reviews.rollups(listOf(a.id)).getValue(a.id).let {
                it.stars shouldBe 2
                it.starsAverage shouldBe 2.0
                it.likes shouldBe 0
            }
            reviews.save("team", rec(a, 1, 5, at = t0.plusSeconds(4)), 0)
            reviews.rollups(listOf(a.id)).getValue(a.id).let {
                it.stars shouldBe 5
                it.starsAverage shouldBe 5.0
                it.ratedBy shouldBe 2
            }
            reviews.picks(a.id).map { it.actorId } shouldContainExactly listOf("team", "guest-1", "guest-2")
            reviews.picks(b.id) shouldBe emptyList()
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `what the clients chose is counted without the team, for all of them or for one`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            shoots.create(s)
            val a = newAsset(s.id, 1)
            val b = newAsset(s.id, 2)
            val c = newAsset(s.id, 3)
            listOf(a, b, c).forEach { assets.create(it) }
            val green = app.shootbox.domain.ColorLabel.GREEN
            val yes = app.shootbox.domain.Flag.YES
            val no = app.shootbox.domain.Flag.NO
            reviews.save("guest-1", rec(a, 1, 5, green, yes, liked = true, at = t0.plusSeconds(1)), 0)
            reviews.save("guest-2", rec(a, 1, 4, green, no, at = t0.plusSeconds(2)).copy(updatedBy = "Lando C."), 0)
            reviews.save("guest-2", rec(b, 1, label = app.shootbox.domain.ColorLabel.RED, at = t0.plusSeconds(3)), 0)
            reviews.save("team", rec(a, 1, 1, at = t0.plusSeconds(4)), 0)
            reviews.save("team", rec(c, 1, 5, at = t0.plusSeconds(5)), 0)

            val all = reviews.clientFeedback(listOf(a.id, b.id, c.id), null)
            all.keys shouldBe setOf(a.id, b.id)
            all.getValue(a.id).let {
                it.average shouldBe 4.5
                it.rated shouldBe 2
                it.likes shouldBe 1
                it.labels.getValue(green) shouldBe 2
                it.flags.getValue(yes) shouldBe 1
                it.flags.getValue(no) shouldBe 1
            }
            all.getValue(b.id).rated shouldBe 0
            reviews.clientFeedback(listOf(a.id, b.id), "guest-2").getValue(a.id).let {
                it.average shouldBe 4.0
                it.likes shouldBe 0
                it.flags.getValue(yes) shouldBe 0
            }
            reviews.clientFeedback(listOf(a.id), "guest-9") shouldBe emptyMap()
            reviews.clientFeedback(emptyList(), null) shouldBe emptyMap()

            val marks = reviews.clientMarks(s.id)
            marks.files shouldBe 2
            marks.clients.map { Triple(it.id, it.name, it.files) } shouldContainExactly
                listOf(Triple("guest-2", "Han Solo", 2), Triple("guest-1", "Han Solo", 1))
            reviews.clientMarks(shoot().id).files shouldBe 0
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `an asset list can be narrowed to what clients marked, or what one client marked`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            shoots.create(s)
            val a = newAsset(s.id, 1)
            val b = newAsset(s.id, 2)
            val c = newAsset(s.id, 3)
            val d = newAsset(s.id, 4)
            listOf(a, b, c, d).forEach { assets.create(it) }
            reviews.save("guest-1", rec(a, 1, liked = true, at = t0.plusSeconds(1)), 0)
            reviews.save("guest-2", rec(b, 1, 3, at = t0.plusSeconds(2)), 0)
            reviews.save("guest-2", rec(c, 1, at = t0.plusSeconds(3)), 0) // a row with no mark in it
            reviews.save("team", rec(d, 1, 5, at = t0.plusSeconds(4)), 0)

            fun names(who: String?) =
                assets
                    .list(s.id, app.shootbox.application.AssetFilter(markedBy = who), null, 10)
                    .items
                    .map { it.filename }
            names(null) shouldBe listOf("IMG_0001.jpg", "IMG_0002.jpg", "IMG_0003.jpg", "IMG_0004.jpg")
            names(app.shootbox.application.CLIENTS_ONLY) shouldBe listOf("IMG_0001.jpg", "IMG_0002.jpg")
            names("guest-2") shouldBe listOf("IMG_0002.jpg")
            names("team") shouldBe emptyList()
            names("nobody") shouldBe emptyList()
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `the clients of a shoot are the people on client links whose session is still good`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            shoots.create(s)
            val clientLink = link(s.id, 1)
            val otherLink = link(s.id, 2, app.shootbox.domain.ShareRole.COLLABORATOR)
            listOf(clientLink, otherLink).forEach { shares.create(it) }

            fun session(
                n: Int,
                on: app.shootbox.application.ShareLink,
                expires: Instant,
                user: String? = null,
            ) = app.shootbox.application.GuestSession(
                "00000000-0000-4000-8000-%012d".format(9700 + n),
                on.id,
                "hash-c$n",
                "Guest $n",
                t0.plusSeconds(n.toLong()),
                expires,
                user,
            )
            shares.createSession(session(1, clientLink, t0.plusSeconds(100)))
            shares.createSession(session(2, clientLink, t0.plusSeconds(100), user = "account-2"))
            shares.createSession(session(3, clientLink, t0.plusSeconds(5))) // gone by now
            shares.createSession(session(4, otherLink, t0.plusSeconds(100))) // a collaborator is not a client
            val now = t0.plusSeconds(50)
            reviews.clientsOf(s.id, now).map { it.id to it.name } shouldContainExactly
                listOf("00000000-0000-4000-8000-000000009701" to "Guest 1", "account-2" to "Guest 2")
            reviews.clientsOf(shoot().id, now) shouldBe emptyList()
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `renaming a guest session renames its comments, drawings and marks, and nobody else's`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            shoots.create(s)
            val l = link(s.id, 1)
            shares.create(l)
            val a = newAsset(s.id, 1)
            assets.create(a)
            val leia = "00000000-0000-4000-8000-0000000000b1"
            val luke = "00000000-0000-4000-8000-0000000000b2"
            for ((n, id) in listOf(leia, luke).withIndex()) {
                shares.createSession(
                    app.shootbox.application.GuestSession(id, l.id, "hash-r$n", "Guest $n", t0, t0.plusSeconds(99)),
                )
            }
            comments.create(comment(a, 1).copy(author = author(id = leia, name = "Leia O.")))
            comments.create(comment(a, 2).copy(author = author(id = luke, name = "Luke S.")))
            // a team member with the same id stays as they are
            comments.create(
                comment(a, 3).copy(author = author(app.shootbox.domain.AuthorKind.USER, leia, "Han S.", false)),
            )
            val pin =
                app.shootbox.domain.Shape(
                    app.shootbox.domain.ShapeType.PIN,
                    listOf(app.shootbox.domain.Point(0.5, 0.5)),
                )
            annotations.create(
                app.shootbox.domain.Annotation(
                    "00000000-0000-4000-8000-000000008601",
                    a.id,
                    1,
                    author(id = leia, name = "Leia O."),
                    pin,
                    null,
                    null,
                    t0,
                ),
            )
            reviews.save(leia, rec(a, 1, 4).copy(updatedBy = "Leia O."), 0) shouldBe true
            reviews.save(luke, rec(a, 1, 2).copy(updatedBy = "Luke S."), 0) shouldBe true

            shares.renameSession(leia, "Leia Organa")

            shares.findSessionById(leia)!!.displayName shouldBe "Leia Organa"
            shares.findSessionById(luke)!!.displayName shouldBe "Guest 1"
            comments.listForAsset(a.id).map { it.author.name } shouldContainExactly
                listOf("Leia Organa", "Luke S.", "Han S.")
            annotations
                .listForAsset(a.id)
                .single()
                .author.name shouldBe "Leia Organa"
            reviews.picks(a.id).associate { it.actorId to it.record.updatedBy } shouldBe
                mapOf(leia to "Leia Organa", luke to "Luke S.")
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `many guests marking at once leave a rollup that matches all their marks`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            shoots.create(s)
            val a = newAsset(s.id, 1)
            assets.create(a)
            val pool =
                java.util.concurrent.Executors
                    .newFixedThreadPool(8)
            val start = java.util.concurrent.CountDownLatch(1)
            val jobs =
                (1..16).map { n ->
                    pool.submit {
                        start.await()
                        reviews.save(
                            "guest-$n",
                            rec(a, 1, n % 5 + 1, liked = n % 2 == 0, at = t0.plusSeconds(n.toLong())),
                            0,
                        )
                    }
                }
            start.countDown()
            jobs.forEach { it.get() }
            pool.shutdown()
            val ratings = (1..16).map { it % 5 + 1 }
            reviews.rollups(listOf(a.id)).getValue(a.id).let {
                it.ratedBy shouldBe 16
                it.starsSum shouldBe ratings.sum()
                it.likes shouldBe 8
                it.updatedAt shouldBe t0.plusSeconds(16)
            }
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `marks that were written before the rollup existed get one when the server starts`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            shoots.create(s)
            val a = newAsset(s.id, 1)
            val b = newAsset(s.id, 2)
            val c = newAsset(s.id, 3)
            listOf(a, b, c).forEach { assets.create(it) }
            // written around the repository, as old data would be
            transaction(p.db) {
                for ((asset, actor, stars) in listOf(
                    Triple(a, "team", 2),
                    Triple(a, "guest-1", 5),
                    Triple(b, "guest-1", 4),
                )) {
                    ReviewStates.insert {
                        it[assetId] = asset.id.value
                        it[actorId] = actor
                        it[ReviewStates.stars] = stars
                        it[labels] = 0
                        it[flag] = null
                        it[liked] = false
                        it[version] = 1
                        it[updatedAt] = t0.toEpochMilli()
                        it[updatedBy] = "Old"
                    }
                }
            }
            reviews.rollups(listOf(a.id, b.id)) shouldBe emptyMap()
            reviews.rebuildMissingSummaries() shouldBe 2
            reviews.rollups(listOf(a.id, b.id, c.id)).mapValues { it.value.stars } shouldBe mapOf(a.id to 2, b.id to 4)
            reviews.rebuildMissingSummaries() shouldBe 0
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `the summary goes with the asset and with the shoot`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            val keep = shoot()
            shoots.create(s)
            shoots.create(keep)
            val a = newAsset(s.id, 1)
            val b = newAsset(s.id, 2)
            val k = newAsset(keep.id, 3)
            listOf(a, b, k).forEach { assets.create(it) }
            listOf(a, b, k).forEach { reviews.save("guest-1", rec(it, 1, 3), 0) }
            assets.delete(a.id)
            reviews.rollups(listOf(a.id, b.id, k.id)).keys shouldBe setOf(b.id, k.id)
            shoots.purge(org1, s.id)
            reviews.rollups(listOf(b.id, k.id)).keys shouldBe setOf(k.id)
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `deleting an asset removes its review states`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            shoots.create(s)
            val a = newAsset(s.id, 1)
            assets.create(a)
            reviews.save("team", rec(a, 1, 3), 0)
            assets.delete(a.id)
            reviews.find(a.id, "team") shouldBe null
        }

    private fun markedShoot(c: Ctx): Pair<ShootId, Map<Int, app.shootbox.domain.Asset>> {
        val s = c.run { shoot() }
        c.shoots.create(s)
        val all =
            (1..6).associateWith { n ->
                if (n == 6) {
                    newAsset(s.id, n, name = "CLIP_1.mp4", kind = app.shootbox.domain.AssetKind.VIDEO)
                } else {
                    newAsset(s.id, n)
                }
            }
        all.values.forEach { c.assets.create(it) }
        val red = app.shootbox.domain.ColorLabel.RED
        val yes = app.shootbox.domain.Flag.YES
        c.reviews.save("team", rec(all.getValue(1), 1, 5, liked = true), 0)
        c.reviews.save("team", rec(all.getValue(2), 1, 5), 0)
        c.reviews.save("team", rec(all.getValue(3), 1, 2, red, liked = true), 0)
        c.reviews.save("team", rec(all.getValue(5), 1, 4, flag = yes), 0)
        // a client: counts where the team has no mark
        c.reviews.save("guest", rec(all.getValue(4), 1, 5, liked = true), 0)
        return s.id to all
    }

    private fun Ctx.walk(
        shootId: ShootId,
        f: AssetFilter,
        pageSize: Int = 2,
    ): List<String> {
        val seen = mutableListOf<String>()
        var key: AssetPageKey? = null
        do {
            val page = assets.list(shootId, f, key, pageSize)
            seen += page.items.map { it.filename }
            key = page.next
        } while (key != null)
        return seen
    }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `assets sort by stars and by likes through a cursor, unmarked ones last`(kind: DbKind) =
        withDb(kind) {
            val (id, _) = markedShoot(this)
            val byStars =
                listOf("IMG_0001.jpg", "IMG_0002.jpg", "IMG_0004.jpg", "IMG_0005.jpg", "IMG_0003.jpg", "CLIP_1.mp4")
            walk(id, AssetFilter(sort = AssetSort.STARS)) shouldContainExactly byStars
            walk(id, AssetFilter(sort = AssetSort.STARS), pageSize = 1) shouldContainExactly byStars
            walk(id, AssetFilter(sort = AssetSort.STARS), pageSize = 6) shouldContainExactly byStars
            val byLikes =
                listOf("IMG_0001.jpg", "IMG_0003.jpg", "IMG_0004.jpg", "CLIP_1.mp4", "IMG_0002.jpg", "IMG_0005.jpg")
            walk(id, AssetFilter(sort = AssetSort.LIKES)) shouldContainExactly byLikes
            walk(id, AssetFilter(sort = AssetSort.LIKES), pageSize = 1) shouldContainExactly byLikes
            walk(id, AssetFilter(sort = AssetSort.STARS, minStars = 4)) shouldContainExactly byStars.take(4)
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `assets filter by what the team and the clients chose`(kind: DbKind) =
        withDb(kind) {
            val (id, _) = markedShoot(this)

            fun names(f: AssetFilter) = walk(id, f)
            names(AssetFilter(minStars = 5)) shouldContainExactly listOf("IMG_0001.jpg", "IMG_0002.jpg", "IMG_0004.jpg")
            names(AssetFilter(minStars = 4)) shouldContainExactly
                listOf("IMG_0001.jpg", "IMG_0002.jpg", "IMG_0004.jpg", "IMG_0005.jpg")
            names(AssetFilter(labels = setOf(app.shootbox.domain.ColorLabel.RED))) shouldContainExactly
                listOf("IMG_0003.jpg")
            names(AssetFilter(hasLabel = true)) shouldContainExactly listOf("IMG_0003.jpg")
            names(AssetFilter(hasLabel = false)).size shouldBe 5
            names(AssetFilter(flag = app.shootbox.domain.Flag.YES)) shouldContainExactly listOf("IMG_0005.jpg")
            names(AssetFilter(liked = true)) shouldContainExactly listOf("IMG_0001.jpg", "IMG_0003.jpg", "IMG_0004.jpg")
            names(AssetFilter(liked = false)) shouldContainExactly listOf("CLIP_1.mp4", "IMG_0002.jpg", "IMG_0005.jpg")
            names(AssetFilter(hasComments = true)) shouldBe emptyList()
            names(AssetFilter(hasComments = false)).size shouldBe 6
            names(
                AssetFilter(minStars = 4, liked = true, kind = app.shootbox.domain.AssetKind.PHOTO),
            ) shouldContainExactly
                listOf("IMG_0001.jpg", "IMG_0004.jpg")
            names(AssetFilter(minStars = 5, labels = setOf(app.shootbox.domain.ColorLabel.RED))) shouldBe emptyList()
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `counts for the filter panel cover the whole shoot and what everybody chose`(kind: DbKind) =
        withDb(kind) {
            val (id, _) = markedShoot(this)
            val other = shoot()
            shoots.create(other)
            assets.create(newAsset(other.id, 9))
            reviews.save("team", rec(newAsset(other.id, 9), 1, 5, liked = true), 0)

            val c = assets.counts(id)
            c.all shouldBe 6
            c.starsFourUp shouldBe 4
            c.liked shouldBe 3
            c.marked shouldBe 5
            c.video shouldBe 1
            c.withComments shouldBe 0
            c.labels shouldBe
                mapOf(
                    app.shootbox.domain.ColorLabel.RED to 1,
                    app.shootbox.domain.ColorLabel.YELLOW to 0,
                    app.shootbox.domain.ColorLabel.GREEN to 0,
                    app.shootbox.domain.ColorLabel.BLUE to 0,
                    app.shootbox.domain.ColorLabel.PURPLE to 0,
                )
            c.flags shouldBe
                mapOf(
                    app.shootbox.domain.Flag.YES to 1,
                    app.shootbox.domain.Flag.MAYBE to 0,
                    app.shootbox.domain.Flag.NO to 0,
                )
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `findMany returns the records of one actor and skips unmarked assets`(kind: DbKind) =
        withDb(kind) {
            val (_, all) = markedShoot(this)
            val found = reviews.findMany(all.values.map { it.id }, "team")
            found.keys shouldBe setOf(all.getValue(1).id, all.getValue(2).id, all.getValue(3).id, all.getValue(5).id)
            reviews.findMany(emptyList(), "team") shouldBe emptyMap()
            reviews.findMany(listOf(all.getValue(4).id), "team") shouldBe emptyMap()
        }

    // ---- share links and guest sessions ----

    private fun link(
        shootId: ShootId,
        n: Int,
        role: app.shootbox.domain.ShareRole = app.shootbox.domain.ShareRole.CLIENT,
    ) = app.shootbox.application.ShareLink(
        id = "00000000-0000-4000-8000-%012d".format(9000 + n),
        shootId = shootId,
        token = "token-%02d-".format(n) + "x".repeat(40),
        role = role,
        permissions = ReviewTools(stars = true, colorLabels = false, downloads = true),
        passwordHash = if (n % 2 == 0) "hash-$n" else null,
        watermark = n % 2 == 1,
        useBranding = true,
        notifyOnActivity = false,
        guestsMayRegister = n % 3 == 0,
        expiresAt = if (n == 3) t0.plusSeconds(3600) else null,
        revokedAt = null,
        createdAt = t0.plusSeconds(n.toLong()),
        createdBy = "00000000-0000-4000-8000-0000000000a1",
        label = "Link $n",
        mode =
            if (n % 2 ==
                0
            ) {
                app.shootbox.domain.ShootMode.PRESENTATION
            } else {
                app.shootbox.domain.ShootMode.COLLABORATION
            },
    )

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `a link keeps its name and mode, and the sessions of each link are counted`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            shoots.create(s)
            val one = link(s.id, 1)
            val two = link(s.id, 2)
            listOf(one, two).forEach { shares.create(it) }
            shares.find(two.id) shouldBe two
            shares.update(one.copy(label = "Leia & family", mode = app.shootbox.domain.ShootMode.PRESENTATION))
            shares.find(one.id)!!.let {
                it.label shouldBe "Leia & family"
                it.mode shouldBe app.shootbox.domain.ShootMode.PRESENTATION
            }
            for (n in 1..3) {
                shares.createSession(
                    app.shootbox.application.GuestSession(
                        "00000000-0000-4000-8000-%012d".format(9800 + n),
                        one.id,
                        "hash-n$n",
                        "Guest $n",
                        t0,
                        t0.plusSeconds(60),
                    ),
                )
            }
            shares.countSessions(listOf(one.id, two.id)) shouldBe mapOf(one.id to 3)
            shares.countSessions(emptyList()) shouldBe emptyMap()
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `share link round trip, lookup by token, update and listing newest first`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            shoots.create(s)
            val other = shoot()
            shoots.create(other)
            val a = link(s.id, 1)
            val b = link(s.id, 2, app.shootbox.domain.ShareRole.COLLABORATOR)
            val c = link(s.id, 3)
            listOf(b, a, c, link(other.id, 4)).forEach { shares.create(it) }

            shares.find(a.id) shouldBe a
            shares.find(c.id) shouldBe c
            shares.findByToken(b.token) shouldBe b
            shares.findByToken("unknown") shouldBe null
            shares.find("missing") shouldBe null
            shares.listForShoot(s.id).map { it.id } shouldContainExactly listOf(c.id, b.id, a.id)

            val changed =
                a.copy(
                    permissions = ReviewTools(),
                    passwordHash = "new",
                    watermark = false,
                    useBranding = false,
                    notifyOnActivity = true,
                    expiresAt = t0.plusSeconds(99),
                    revokedAt = t0.plusSeconds(50),
                )
            shares.update(changed)
            shares.find(a.id) shouldBe changed
            shares.find(b.id) shouldBe b
            shares.update(changed.copy(passwordHash = null, expiresAt = null, revokedAt = null))
            shares.find(a.id)!!.let {
                it.passwordHash shouldBe null
                it.expiresAt shouldBe null
                it.revokedAt shouldBe null
            }
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `share tokens are unique`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            shoots.create(s)
            val a = link(s.id, 1)
            shares.create(a)
            shouldThrow<Exception> { shares.create(link(s.id, 2).copy(token = a.token)) }
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `guest sessions are found by token hash and expired ones are swept`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            shoots.create(s)
            val l = link(s.id, 1)
            shares.create(l)

            fun session(
                n: Int,
                expires: Instant,
            ) = app.shootbox.application.GuestSession(
                "00000000-0000-4000-8000-%012d".format(9500 + n),
                l.id,
                "hash-$n",
                "Guest $n",
                t0,
                expires,
            )
            val live = session(1, t0.plusSeconds(100))
            val old = session(2, t0.plusSeconds(10))
            shares.createSession(live)
            shares.createSession(old)
            shares.findSession("hash-1") shouldBe live
            shares.findSession("hash-9") shouldBe null
            shares.deleteExpiredSessions(t0.plusSeconds(10)) shouldBe 1
            shares.findSession("hash-2") shouldBe null
            shares.findSession("hash-1") shouldBe live
            shouldThrow<Exception> { shares.createSession(session(3, t0.plusSeconds(5)).copy(tokenHash = "hash-1")) }
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `purging a shoot removes its links and sessions but not those of other shoots`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            val keep = shoot()
            shoots.create(s)
            shoots.create(keep)
            val l = link(s.id, 1)
            val k = link(keep.id, 2)
            shares.create(l)
            shares.create(k)
            shares.createSession(
                app.shootbox.application.GuestSession(
                    "00000000-0000-4000-8000-000000009501",
                    l.id,
                    "h1",
                    "A",
                    t0,
                    t0.plusSeconds(60),
                ),
            )
            shares.createSession(
                app.shootbox.application.GuestSession(
                    "00000000-0000-4000-8000-000000009502",
                    k.id,
                    "h2",
                    "B",
                    t0,
                    t0.plusSeconds(60),
                ),
            )
            shoots.purge(org1, s.id)
            shares.find(l.id) shouldBe null
            shares.findSession("h1") shouldBe null
            shares.find(k.id) shouldBe k
            shares.findSession("h2")!!.displayName shouldBe "B"
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `the team sees what everybody chose, a guest only their own marks`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            shoots.create(s)
            val a1 = newAsset(s.id, 1)
            val a2 = newAsset(s.id, 2)
            val pending = newAsset(s.id, 3).copy(state = app.shootbox.domain.AssetState.PROCESSING)
            listOf(a1, a2, pending).forEach { assets.create(it) }
            reviews.save("team", rec(a1, 1, 5, liked = true), 0)
            reviews.save("guest-1", rec(a2, 1, 4, app.shootbox.domain.ColorLabel.RED), 0)

            fun names(f: AssetFilter) = assets.list(s.id, f, null, 10).items.map { it.filename }
            names(AssetFilter(minStars = 4)) shouldContainExactly listOf(a1.filename, a2.filename)
            names(AssetFilter(minStars = 4, reviewActor = "guest-1")) shouldContainExactly listOf(a2.filename)
            names(AssetFilter(reviewActor = "guest-1", sort = AssetSort.STARS)) shouldContainExactly
                listOf(a2.filename, a1.filename, pending.filename)
            names(AssetFilter(readyOnly = true)) shouldContainExactly listOf(a1.filename, a2.filename)
            names(AssetFilter()) shouldContainExactly listOf(a1.filename, a2.filename, pending.filename)

            assets.counts(s.id).let {
                it.all shouldBe 3
                it.starsFourUp shouldBe 2
                it.liked shouldBe 1
                it.labels.getValue(app.shootbox.domain.ColorLabel.RED) shouldBe 1
            }
            // a record whose marks were all taken back is not a mark
            reviews.save("guest-1", rec(a1, 1), 0)
            assets.counts(s.id, "guest-1", readyOnly = true).let {
                it.marked shouldBe 1
                it.all shouldBe 2
                it.starsFourUp shouldBe 1
                it.liked shouldBe 0
                it.labels.getValue(app.shootbox.domain.ColorLabel.RED) shouldBe 1
            }
        }

    // ---- comments and annotations ----

    private fun author(
        kind: app.shootbox.domain.AuthorKind = app.shootbox.domain.AuthorKind.GUEST,
        id: String = "00000000-0000-4000-8000-0000000000b1",
        name: String = "Lando C.",
        client: Boolean = true,
    ) = app.shootbox.domain.Author(kind, id, name, client)

    private fun comment(
        a: app.shootbox.domain.Asset,
        n: Int,
        body: String = "Comment $n",
        timecode: app.shootbox.domain.Timecode? = null,
    ) = app.shootbox.domain.Comment(
        "00000000-0000-4000-8000-%012d".format(8000 + n),
        a.id,
        1,
        author(),
        body,
        timecode,
        false,
        t0.plusSeconds(n.toLong()),
    )

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `comments round trip, update, list oldest first and delete`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            shoots.create(s)
            val a = newAsset(s.id, 1)
            val b = newAsset(s.id, 2)
            assets.create(a)
            assets.create(b)
            val long = "Zażółć gęślą jaźń 🙂 ".repeat(150).trim() // multi-byte, over 2000 characters
            val c3 = comment(a, 3, long)
            val c1 = comment(a, 1, timecode = app.shootbox.domain.Timecode(1500, 2500))
            val c2 =
                comment(
                    a,
                    2,
                    timecode = app.shootbox.domain.Timecode(900),
                ).copy(
                    author =
                        author(
                            app.shootbox.domain.AuthorKind.USER,
                            "00000000-0000-4000-8000-0000000000a1",
                            "Han Solo",
                            false,
                        ),
                )
            listOf(c3, c1, c2, comment(b, 4)).forEach { comments.create(it) }

            comments.find(c3.id) shouldBe c3
            comments.find(c1.id) shouldBe c1
            comments.find(c2.id) shouldBe c2
            comments.find("missing") shouldBe null
            comments.listForAsset(a.id).map { it.id } shouldContainExactly listOf(c1.id, c2.id, c3.id)
            comments.countForAsset(a.id) shouldBe 3
            comments.countByAssets(listOf(a.id, b.id, app.shootbox.domain.AssetId("none"))) shouldBe
                mapOf(a.id to 3, b.id to 1)
            comments.countByAssets(emptyList()) shouldBe emptyMap()

            val edited = c1.copy(body = "Changed", resolved = true, editedAt = t0.plusSeconds(99))
            comments.update(edited)
            comments.find(c1.id) shouldBe edited
            comments.find(c2.id) shouldBe c2
            comments.delete(c2.id)
            comments.find(c2.id) shouldBe null
            comments.countForAsset(a.id) shouldBe 2
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `annotations round trip with every shape, list oldest first and delete`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            shoots.create(s)
            val a = newAsset(s.id, 1)
            assets.create(a)

            fun note(
                n: Int,
                shape: app.shootbox.domain.Shape,
                text: String? = "Note $n",
                tc: app.shootbox.domain.Timecode? = null,
            ) = app.shootbox.domain.Annotation(
                "00000000-0000-4000-8000-%012d".format(8500 + n),
                a.id,
                1,
                author(),
                shape,
                text,
                tc,
                t0.plusSeconds(n.toLong()),
            )
            val p = app.shootbox.domain.Point(0.125, 0.875)
            val q = app.shootbox.domain.Point(0.5, 0.3333333333333333)
            val all =
                listOf(
                    note(1, app.shootbox.domain.Shape(app.shootbox.domain.ShapeType.PIN, listOf(p), "#FFD84D")),
                    note(2, app.shootbox.domain.Shape(app.shootbox.domain.ShapeType.RECT, listOf(p, q)), null),
                    note(
                        3,
                        app.shootbox.domain.Shape(app.shootbox.domain.ShapeType.ELLIPSE, listOf(p, q), "#000000"),
                        "x",
                        app.shootbox.domain.Timecode(5, 9),
                    ),
                    note(4, app.shootbox.domain.Shape(app.shootbox.domain.ShapeType.ARROW, listOf(q, p))),
                    note(
                        5,
                        app.shootbox.domain.Shape(
                            app.shootbox.domain.ShapeType.FREEHAND,
                            List(300) {
                                app.shootbox.domain.Point(
                                    it / 300.0,
                                    1 - it / 300.0,
                                )
                            },
                        ),
                    ),
                )
            all.reversed().forEach { annotations.create(it) }
            all.forEach { annotations.find(it.id) shouldBe it }
            annotations.listForAsset(a.id) shouldContainExactly all
            annotations.countForAsset(a.id) shouldBe 5
            annotations.delete(all[0].id)
            annotations.find(all[0].id) shouldBe null
            annotations.countForAsset(a.id) shouldBe 4
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `the asset list filters, counts and sums by comments`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            shoots.create(s)
            val a1 = newAsset(s.id, 1)
            val a2 = newAsset(s.id, 2)
            val a3 = newAsset(s.id, 3)
            val a4 = newAsset(s.id, 4).copy(state = app.shootbox.domain.AssetState.PROCESSING)
            listOf(a1, a2, a3, a4).forEach { assets.create(it) }
            comments.create(comment(a1, 1))
            comments.create(comment(a1, 2))
            comments.create(comment(a3, 3))
            comments.create(comment(a4, 4))

            fun names(f: AssetFilter) = assets.list(s.id, f, null, 10).items.map { it.filename }
            names(AssetFilter(hasComments = true)) shouldContainExactly listOf(a1.filename, a3.filename, a4.filename)
            names(AssetFilter(hasComments = false)) shouldContainExactly listOf(a2.filename)
            names(AssetFilter(hasComments = true, readyOnly = true)) shouldContainExactly
                listOf(a1.filename, a3.filename)
            assets.counts(s.id).withComments shouldBe 3
            assets.counts(s.id, readyOnly = true).withComments shouldBe 2
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `deleting an asset or purging a shoot removes comments and annotations`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            val keep = shoot()
            shoots.create(s)
            shoots.create(keep)
            val a = newAsset(s.id, 1)
            val b = newAsset(s.id, 2)
            val k = newAsset(keep.id, 3)
            listOf(a, b, k).forEach { assets.create(it) }

            fun pin(
                n: Int,
                asset: app.shootbox.domain.Asset,
            ) = app.shootbox.domain.Annotation(
                "00000000-0000-4000-8000-%012d".format(8600 + n),
                asset.id,
                1,
                author(),
                app.shootbox.domain.Shape(
                    app.shootbox.domain.ShapeType.PIN,
                    listOf(app.shootbox.domain.Point(0.5, 0.5)),
                ),
                null,
                null,
                t0,
            )
            listOf(a, b, k).forEachIndexed { i, asset ->
                comments.create(comment(asset, 10 + i))
                revisions.create(revision(asset, 1))
                annotations.create(pin(i, asset))
            }
            assets.delete(a.id)
            revisions.listForAsset(a.id) shouldBe emptyList()
            comments.countForAsset(a.id) shouldBe 0
            annotations.countForAsset(a.id) shouldBe 0
            comments.countForAsset(b.id) shouldBe 1
            shoots.purge(org1, s.id)
            comments.countForAsset(b.id) shouldBe 0
            annotations.countForAsset(b.id) shouldBe 0
            revisions.listForAsset(b.id) shouldBe emptyList()
            revisions.listForAsset(k.id).size shouldBe 1
            comments.countForAsset(k.id) shouldBe 1
            annotations.countForAsset(k.id) shouldBe 1
        }

    // ---- revisions ----

    private fun revision(
        a: app.shootbox.domain.Asset,
        n: Int,
        state: app.shootbox.domain.RevisionState = app.shootbox.domain.RevisionState.READY,
        visible: Boolean = true,
    ) = app.shootbox.domain.Revision(
        a.id,
        n,
        if (n >
            1
        ) {
            "Label $n"
        } else {
            null
        },
        if (n > 1) "Note ü $n" else null,
        "IMG_$n.jpg",
        state,
        false,
        null,
        null,
        "Han Solo",
        t0.plusSeconds(n.toLong()),
        visible,
        n % 2 == 0,
        if (n > 1) listOf("c-$n", "c-x") else emptyList(),
        "originals/s/${a.id.value}/$n",
        "image/jpeg",
        1000L + n,
        "sha-$n",
        600 + n,
        400 + n,
        null,
        "sRGB",
    )

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `revisions round trip, update, list oldest first, refuse a taken number and delete`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            shoots.create(s)
            val a = newAsset(s.id, 1)
            val b = newAsset(s.id, 2)
            assets.create(a)
            assets.create(b)
            val r2 = revision(a, 2)
            revisions.create(revision(a, 3)) shouldBe true
            revisions.create(revision(a, 1)) shouldBe true
            revisions.create(r2) shouldBe true
            revisions.create(revision(b, 1)) shouldBe true

            revisions.create(r2.copy(label = "duplicate")) shouldBe false
            revisions.find(a.id, 2) shouldBe r2
            revisions.find(a.id, 9) shouldBe null
            revisions.find(app.shootbox.domain.AssetId("none"), 1) shouldBe null
            revisions.listForAsset(a.id).map { it.number } shouldContainExactly listOf(1, 2, 3)

            val changed =
                r2.copy(
                    state = app.shootbox.domain.RevisionState.FAILED,
                    approved = true,
                    approvedAt = t0.plusSeconds(99),
                    approvedBy = "Rey P.",
                    approvedById = "user-9",
                    label = null,
                    note = null,
                    resolvesCommentIds = emptyList(),
                    width = null,
                    colorProfile = null,
                )
            revisions.update(changed)
            revisions.find(a.id, 2) shouldBe changed
            revisions.find(a.id, 3) shouldBe revision(a, 3)
            revisions.delete(a.id, 2)
            revisions.find(a.id, 2) shouldBe null
            revisions.listForAsset(a.id).map { it.number } shouldContainExactly listOf(1, 3)
            revisions.listForAsset(b.id).size shouldBe 1
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `the newest revision shown to clients is found for many assets at once`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            shoots.create(s)
            val a = newAsset(s.id, 1)
            val b = newAsset(s.id, 2)
            val c = newAsset(s.id, 3)
            listOf(a, b, c).forEach { assets.create(it) }
            val processing = app.shootbox.domain.RevisionState.PROCESSING
            listOf(
                revision(a, 1),
                revision(a, 2, visible = false),
                revision(a, 3, processing),
                revision(b, 1),
                revision(b, 2),
                revision(b, 3, visible = false),
                revision(c, 1, processing),
            ).forEach { revisions.create(it) }
            val latest = revisions.latestVisible(listOf(a.id, b.id, c.id))
            latest.mapValues { it.value.number } shouldBe mapOf(a.id to 1, b.id to 2)
            revisions.latestVisible(emptyList()) shouldBe emptyMap()
            revisions.latestVisible(listOf(c.id)) shouldBe emptyMap()
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `jobs and uploads remember their revision`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            shoots.create(s)
            val a = newAsset(s.id, 1)
            assets.create(a)
            jobs.enqueue(a.id, t0)
            jobs.enqueue(a.id, t0.plusSeconds(1), 3)
            jobs.claimNext(t0.plusSeconds(5))!!.revision shouldBe 1
            jobs.claimNext(t0.plusSeconds(5))!!.revision shouldBe 3

            val upload =
                app.shootbox.application.Upload(
                    "00000000-0000-4000-8000-000000009901",
                    a.id,
                    s.id,
                    10,
                    5,
                    null,
                    UploadState.OPEN,
                    t0,
                    revision = 4,
                )
            uploads.create(upload)
            uploads.find(upload.id) shouldBe upload
            uploads.create(upload.copy(id = "00000000-0000-4000-8000-000000009902", revision = 1))
            uploads.find("00000000-0000-4000-8000-000000009902")!!.revision shouldBe 1
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `a revision resolves only the open comments of its own asset`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            shoots.create(s)
            val a = newAsset(s.id, 1)
            val b = newAsset(s.id, 2)
            assets.create(a)
            assets.create(b)
            val c1 = comment(a, 1)
            val c2 = comment(a, 2)
            val c3 = comment(a, 3).copy(resolved = true)
            val elsewhere = comment(b, 4)
            listOf(c1, c2, c3, elsewhere).forEach { comments.create(it) }

            comments.resolveByRevision(listOf(c1.id, c3.id, elsewhere.id, "missing"), a.id, 2) shouldBe 1
            comments.find(c1.id) shouldBe c1.copy(resolved = true, resolvedInRevision = 2)
            comments.find(c2.id) shouldBe c2
            comments.find(c3.id) shouldBe c3
            comments.find(elsewhere.id) shouldBe elsewhere
            comments.resolveByRevision(listOf(c1.id), a.id, 3) shouldBe 0
            comments.resolveByRevision(emptyList(), a.id, 3) shouldBe 0
            comments.update(comments.find(c1.id)!!.copy(resolved = false, resolvedInRevision = null))
            comments.find(c1.id) shouldBe c1
        }

    // ---- activity ----

    private fun logged(
        n: Int,
        action: String,
        shoot: ShootId?,
        kind: app.shootbox.application.ActorKind?,
        actorId: String?,
        org: OrgId = org1,
        asset: String? = null,
        data: Map<String, String> = emptyMap(),
    ) = app.shootbox.application.AuditEntry(
        "00000000-0000-4000-8000-%012d".format(7700 + n),
        org,
        shoot,
        "Actor $n",
        action,
        data,
        t0.plusSeconds(n.toLong()),
        actorId,
        kind,
        asset,
    )

    private fun query(
        actions: Set<String> = setOf("comment.created", "review.changed"),
        f: app.shootbox.application.ActivityQuery.() -> app.shootbox.application.ActivityQuery = { this },
    ) = app.shootbox.application
        .ActivityQuery(org1, actions, limit = 50)
        .f()

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `activity reads the audit log newest first with shoot names, actors and filters`(kind: DbKind) =
        withDb(kind) {
            val s1 = shoot(name = "Summer")
            val s2 = shoot(name = "Autumn")
            shoots.create(s1)
            shoots.create(s2)
            val team = app.shootbox.application.ActorKind.TEAM
            val client = app.shootbox.application.ActorKind.CLIENT
            listOf(
                logged(
                    1,
                    "comment.created",
                    s1.id,
                    client,
                    "g1",
                    asset = "00000000-0000-4000-8000-000000000a01",
                    data =
                        mapOf(
                            "asset" to "ü.jpg",
                        ),
                ),
                logged(2, "review.changed", s1.id, client, "g1", data = mapOf("group" to "label:green")),
                logged(3, "comment.created", s2.id, team, "u1"),
                logged(4, "auth.login", null, team, "u1"),
                logged(5, "comment.created", s1.id, null, null),
                logged(6, "comment.created", s1.id, client, "g2", org = org2),
                logged(7, "comment.created", null, team, "u1"),
            ).forEach { audit.record(it) }

            val all = activity.events(query())
            all.map { it.actor } shouldContainExactly listOf("Actor 7", "Actor 5", "Actor 3", "Actor 2", "Actor 1")
            all.last().let {
                it.shootName shouldBe "Summer"
                it.shootId shouldBe s1.id
                it.assetId?.value shouldBe "00000000-0000-4000-8000-000000000a01"
                it.actorId shouldBe "g1"
                it.actorKind shouldBe client
                it.data shouldBe mapOf("asset" to "ü.jpg")
                it.at shouldBe t0.plusSeconds(1)
            }
            all.first().shootName shouldBe null
            // an entry without a kind is the system's
            all[1].actorKind shouldBe app.shootbox.application.ActorKind.SYSTEM

            fun names(q: app.shootbox.application.ActivityQuery) = activity.events(q).map { it.actor }
            names(query { copy(shootIds = setOf(s2.id)) }) shouldContainExactly listOf("Actor 3")
            names(query { copy(kinds = setOf(client)) }) shouldContainExactly listOf("Actor 2", "Actor 1")
            names(query { copy(actorId = "u1") }) shouldContainExactly listOf("Actor 7", "Actor 3")
            names(
                query {
                    copy(exceptActorId = "g1")
                },
            ) shouldContainExactly listOf("Actor 7", "Actor 5", "Actor 3") // unnamed actors stay
            names(query { copy(since = t0.plusSeconds(3)) }) shouldContainExactly listOf("Actor 7", "Actor 5")
            names(query { copy(actions = setOf("auth.login")) }) shouldContainExactly listOf("Actor 4")
            names(query { copy(limit = 2) }) shouldContainExactly listOf("Actor 7", "Actor 5")
            names(
                query { copy(after = app.shootbox.application.ActivityKey(t0.plusSeconds(5), all[1].id)) },
            ) shouldContainExactly
                listOf("Actor 3", "Actor 2", "Actor 1")
            activity.events(query { copy(orgId = org2) }).map { it.actor } shouldContainExactly listOf("Actor 6")
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `activity names the shoots that have matching entries`(kind: DbKind) =
        withDb(kind) {
            val s1 = shoot(name = "One").also { shoots.create(it) }
            val s2 = shoot(name = "Two").also { shoots.create(it) }
            val s3 = shoot(name = "Three").also { shoots.create(it) }
            val client = app.shootbox.application.ActorKind.CLIENT
            val team = app.shootbox.application.ActorKind.TEAM
            listOf(
                logged(1, "comment.created", s1.id, client, "g1"),
                logged(2, "comment.created", s1.id, client, "g1"),
                logged(3, "review.changed", s2.id, team, "u1"),
                logged(4, "comment.created", s3.id, null, null),
                logged(5, "comment.created", null, team, "u1"),
                logged(6, "comment.created", s3.id, client, "g2", org = org2),
            ).forEach { audit.record(it) }
            activity.shootsWith(query()) shouldBe setOf(s1.id, s2.id, s3.id)
            activity.shootsWith(query { copy(kinds = setOf(client, team)) }) shouldBe setOf(s1.id, s2.id)
            activity.shootsWith(query { copy(since = t0.plusSeconds(2)) }) shouldBe setOf(s2.id, s3.id)
            activity.shootsWith(query { copy(shootIds = setOf(s2.id, s3.id), kinds = setOf(client)) }) shouldBe
                emptySet()
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `activity pages through entries of the same second by their id`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            shoots.create(s)
            (1..7).forEach {
                audit.record(
                    logged(it, "comment.created", s.id, app.shootbox.application.ActorKind.TEAM, "u").copy(at = t0),
                )
            }
            val seen = mutableListOf<String>()
            var key: app.shootbox.application.ActivityKey? = null
            do {
                val page = activity.events(query { copy(after = key, limit = 3) })
                seen += page.map { it.id }
                key = page.lastOrNull()?.let { app.shootbox.application.ActivityKey(it.at, it.id) }
            } while (page.size == 3)
            seen.size shouldBe 7
            seen.toSet().size shouldBe 7
            seen shouldBe seen.sortedDescending()
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `where a reader stopped is kept and replaced`(kind: DbKind) =
        withDb(kind) {
            activity.readAt("u1") shouldBe null
            activity.markRead("u1", t0)
            activity.readAt("u1") shouldBe t0
            activity.markRead("u1", t0.plusSeconds(60))
            activity.readAt("u1") shouldBe t0.plusSeconds(60)
            activity.markRead("u2", t0.plusSeconds(5))
            activity.readAt("u1") shouldBe t0.plusSeconds(60)
            activity.readAt("u2") shouldBe t0.plusSeconds(5)
        }

    // ---- shoot cards: stats, counts, needs review ----

    private fun clientComment(
        a: app.shootbox.domain.Asset,
        n: Int,
        client: Boolean = true,
        resolved: Boolean = false,
    ) = comment(a, n).copy(author = author(client = client), resolved = resolved)

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `a shoot shows likes, selected files, comments, downloads and upload progress`(kind: DbKind) =
        withDb(kind) {
            val busy = shoot(name = "Busy")
            val quiet = shoot(name = "Quiet")
            shoots.create(busy)
            shoots.create(quiet)
            val ready = (1..3).map { newAsset(busy.id, it) }
            val processing = newAsset(busy.id, 4).copy(state = app.shootbox.domain.AssetState.PROCESSING)
            val uploading = newAsset(busy.id, 5).copy(state = app.shootbox.domain.AssetState.UPLOADING)
            val failed = newAsset(busy.id, 6).copy(state = app.shootbox.domain.AssetState.FAILED)
            val other = newAsset(quiet.id, 7)
            (ready + listOf(processing, uploading, failed, other)).forEach { assets.create(it) }
            val yes = app.shootbox.domain.Flag.YES
            reviews.save("team", rec(ready[0], 1, 5, flag = yes, liked = true), 0)
            reviews.save("guest-1", rec(ready[0], 1, 4, liked = true), 0)
            reviews.save("guest-1", rec(ready[1], 1, 3, flag = yes, liked = true), 0)
            reviews.save("guest-2", rec(ready[2], 1, 2), 0)
            reviews.save("team", rec(other, 1, 5, flag = yes, liked = true), 0) // another shoot
            comments.create(comment(ready[0], 1))
            comments.create(comment(ready[0], 2))
            comments.create(comment(other, 3))
            repeat(
                2,
            ) { audit.record(logged(it, "asset.downloaded", busy.id, app.shootbox.application.ActorKind.CLIENT, "g")) }
            audit.record(logged(9, "asset.downloaded", quiet.id, app.shootbox.application.ActorKind.CLIENT, "g"))
            audit.record(logged(10, "comment.created", busy.id, app.shootbox.application.ActorKind.CLIENT, "g"))

            val view = shoots.find(org1, busy.id)!!
            view.assetCount shouldBe 6
            view.stats.likes shouldBe 3
            view.stats.selected shouldBe 2
            view.stats.comments shouldBe 2
            view.stats.downloads shouldBe 2
            // 3 ready, 2 on the way, the failed one is not waited for
            view.stats.uploadProgress shouldBe 3.0 / 5.0
            shoots.find(org1, quiet.id)!!.stats.let {
                it.likes shouldBe 1
                it.selected shouldBe 1
                it.comments shouldBe 1
                it.downloads shouldBe 1
                it.uploadProgress shouldBe null
            }
            val listed = shoots.list(org1, ShootFilter(), null, 10).items.associateBy { it.shoot.name }
            listed.getValue("Busy").stats shouldBe view.stats
            listed.getValue("Quiet").stats.likes shouldBe 1
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `a shoot needs review while a client comment is open, and counts follow`(kind: DbKind) =
        withDb(kind) {
            val a = shoot(name = "A", mode = ShootMode.COLLABORATION)
            val b = shoot(name = "B", mode = ShootMode.PRESENTATION)
            val c = shoot(name = "C", mode = ShootMode.COLLABORATION)
            val d = shoot(name = "D", mode = ShootMode.COLLABORATION, status = ShootStatus.ARCHIVED)
            val e = shoot(name = "E", mode = ShootMode.PRESENTATION)
            listOf(a, b, c, d, e).forEach { shoots.create(it) }
            val assetOf =
                listOf(a, b, c, d, e).mapIndexed {
                    i,
                    s,
                    ->
                    newAsset(s.id, 10 + i).also { x -> assets.create(x) }
                }
            comments.create(clientComment(assetOf[0], 1)) // open, by a client
            comments.create(clientComment(assetOf[1], 2, resolved = true)) // answered
            comments.create(clientComment(assetOf[2], 3, client = false)) // by the team
            comments.create(clientComment(assetOf[3], 4)) // open, but the shoot is archived
            comments.create(clientComment(assetOf[4], 5))
            comments.create(clientComment(assetOf[4], 6, resolved = true))

            fun names(f: ShootFilter) =
                shoots
                    .list(org1, f, null, 20)
                    .items
                    .map { it.shoot.name }
                    .sorted()
            names(ShootFilter(needsReview = true)) shouldContainExactly listOf("A", "E")
            names(ShootFilter(needsReview = false)) shouldContainExactly listOf("B", "C")
            names(ShootFilter(needsReview = true, mode = ShootMode.PRESENTATION)) shouldContainExactly listOf("E")
            names(ShootFilter()) shouldContainExactly listOf("A", "B", "C", "E")

            shoots.counts(org1, null) shouldBe
                app.shootbox.application.ShootCounts(all = 4, collaboration = 2, presentation = 2, needsReview = 2)
            shoots.counts(org1, setOf(a.id.value, b.id.value)) shouldBe
                app.shootbox.application.ShootCounts(all = 2, collaboration = 1, presentation = 1, needsReview = 1)
            shoots.counts(org2, null) shouldBe app.shootbox.application.ShootCounts()
        }

    // ---- storage used ----

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `storage used adds every revision and every rendition of the organization`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            val other = shoot(org = org2)
            shoots.create(s)
            shoots.create(other)
            val a = newAsset(s.id, 1)
            val b = newAsset(s.id, 2)
            val foreign = newAsset(other.id, 3)
            listOf(a, b, foreign).forEach { assets.create(it) }
            storageUsage.usedBytes(org1) shouldBe 0
            listOf(
                revision(a, 1),
                revision(a, 2),
                revision(b, 1),
                revision(foreign, 1),
            ).forEach { revisions.create(it) }

            fun rendition(
                asset: app.shootbox.domain.Asset,
                bytes: Long,
            ) = app.shootbox.application.Rendition(
                asset.id,
                1,
                app.shootbox.application.RenditionKind.THUMB,
                "r/${asset.id.value}",
                10,
                10,
                "image/jpeg",
                bytes,
                null,
            )
            renditions.replace(a.id, 1, listOf(rendition(a, 500)), t0)
            renditions.replace(foreign.id, 1, listOf(rendition(foreign, 9_000)), t0)
            // sizes of the test revisions are 1001, 1002 and 1001
            storageUsage.usedBytes(org1) shouldBe 1001 + 1002 + 1001 + 500
            storageUsage.usedBytes(org2) shouldBe 1001 + 9_000
        }

    // ---- covers ----

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `a cover is only set when there is none, and a deleted cover is replaced by the oldest file that is ready`(
        kind: DbKind,
    ) = withDb(kind) {
        val s = shoot()
        shoots.create(s)
        val a = newAsset(s.id, 1)
        val b = newAsset(s.id, 2)
        val c = newAsset(s.id, 3)
        val pending = newAsset(s.id, 0).copy(state = app.shootbox.domain.AssetState.PROCESSING)
        listOf(a, b, c, pending).forEach { assets.create(it) }
        shoots.find(org1, s.id)!!.shoot.coverAssetId shouldBe null
        shoots.setCoverIfMissing(s.id, b.id)
        shoots.find(org1, s.id)!!.shoot.coverAssetId shouldBe b.id.value
        shoots.setCoverIfMissing(s.id, a.id)
        shoots.find(org1, s.id)!!.shoot.coverAssetId shouldBe b.id.value
        assets.delete(c.id) // not the cover: nothing changes
        shoots.find(org1, s.id)!!.shoot.coverAssetId shouldBe b.id.value
        assets.delete(b.id)
        shoots.find(org1, s.id)!!.shoot.coverAssetId shouldBe a.id.value // the pending one is older but not ready
        assets.delete(a.id)
        shoots.find(org1, s.id)!!.shoot.coverAssetId shouldBe null
    }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `a shoot is password protected while a link with a password works`(kind: DbKind) =
        withDb(kind) {
            val now = Instant.now()
            val names = listOf("Active", "Revoked", "Expired", "OpenLink", "Future", "NoLink")
            val shootsByName = names.associateWith { shoot(name = it).also { s -> shoots.create(s) } }
            var n = 0

            fun add(
                name: String,
                password: Boolean,
                revoked: Boolean = false,
                expires: Instant? = null,
            ) = shares.create(
                link(shootsByName.getValue(name).id, ++n).copy(
                    passwordHash = if (password) "hash" else null,
                    revokedAt = if (revoked) now else null,
                    expiresAt = expires,
                ),
            )
            add("Active", password = true)
            add("Revoked", password = true, revoked = true)
            add("Expired", password = true, expires = now.minusSeconds(3600))
            add("OpenLink", password = false)
            add("Future", password = true, expires = now.plusSeconds(3600))
            val byName =
                shoots.list(org1, ShootFilter(), null, 20).items.associate {
                    it.shoot.name to
                        it.stats.passwordProtected
                }
            byName shouldBe
                mapOf(
                    "Active" to true,
                    "Revoked" to false,
                    "Expired" to false,
                    "OpenLink" to false,
                    "Future" to true,
                    "NoLink" to false,
                )
            shoots.find(org1, shootsByName.getValue("Active").id)!!.stats.passwordProtected shouldBe true
            shoots.find(org1, shootsByName.getValue("Revoked").id)!!.stats.passwordProtected shouldBe false
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `the look of a gallery is kept per shoot, may leave fields unset, and an empty look removes the row`(
        kind: DbKind,
    ) = withDb(kind) {
        val a = shoot("A").also(shoots::create)
        val b = shoot("B").also(shoots::create)
        shootLooks.find(a.id) shouldBe null
        val first =
            ShootLook(
                galleryTitle = "The Millers",
                studioName = "Solo Weddings",
                theme = Theme.MARITIME,
                accentColor = "#ABCDEF",
                proofingCanvasBrightness = 70,
                showColorProfile = false,
            )
        shootLooks.save(a.id, first, t0)
        shootLooks.find(a.id) shouldBe first
        // saving again replaces the row, and fields may be unset
        val second = ShootLook(theme = Theme.LIGHT)
        shootLooks.save(a.id, second, t0.plusSeconds(5))
        shootLooks.find(a.id) shouldBe second
        shootLooks.find(b.id) shouldBe null
        shootLooks.save(b.id, first, t0)
        transaction(p.db) { ShootLooks.selectAll().count() } shouldBe 2L
        shootLooks.save(a.id, ShootLook(), t0.plusSeconds(9))
        shootLooks.find(a.id) shouldBe null
        shootLooks.find(b.id) shouldBe first
        // purging the shoot takes its look with it
        shoots.purge(org1, b.id)
        shootLooks.find(b.id) shouldBe null
        transaction(p.db) { ShootLooks.selectAll().count() } shouldBe 0L
    }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `branding is saved once per organization, replaced as a whole and read back`(kind: DbKind) =
        withDb(kind) {
            branding.find(org1) shouldBe null
            val first =
                Branding(
                    theme = Theme.LIGHT_GRAY,
                    accentColor = "#ABCDEF",
                    studioName = "Solo Studio",
                    proofingCanvasBrightness = 56,
                    showColorProfile = false,
                    softProof = true,
                    clientsMayChangeTheme = true,
                )
            branding.save(org1, first, t0)
            branding.find(org1) shouldBe first
            // saving again replaces the row, and may clear the optional fields
            val second = Branding(theme = Theme.MARITIME)
            branding.save(org1, second, t0.plusSeconds(5))
            branding.find(org1) shouldBe second
            branding.find(org2) shouldBe null
            branding.save(org2, first, t0)
            branding.find(org2) shouldBe first
            branding.find(org1) shouldBe second
            transaction(p.db) { OrgBranding.selectAll().count() } shouldBe 2L
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `a user's look is saved once, replaced as a whole and read back`(kind: DbKind) =
        withDb(kind) {
            users.create(user(), "h")
            users.create(user("00000000-0000-4000-8000-0000000000a2", "rey@rebels.example"), "h")
            val a = UserId("00000000-0000-4000-8000-0000000000a1")
            val b = UserId("00000000-0000-4000-8000-0000000000a2")
            userAppearance.find(a) shouldBe null
            val first = UserAppearance(Theme.LIGHT_GRAY, "#ABCDEF")
            userAppearance.save(a, first, t0)
            userAppearance.find(a) shouldBe first
            // saving again replaces the row, and may clear the accent
            val second = UserAppearance(Theme.MARITIME)
            userAppearance.save(a, second, t0.plusSeconds(5))
            userAppearance.find(a) shouldBe second
            userAppearance.find(b) shouldBe null
            userAppearance.save(b, first, t0)
            userAppearance.find(b) shouldBe first
            userAppearance.find(a) shouldBe second
            transaction(p.db) { UserAppearances.selectAll().count() } shouldBe 2L
        }

    // ---- people on a shoot ----

    private val pat = "00000000-0000-4000-8000-0000000000c1"
    private val ren = "00000000-0000-4000-8000-0000000000c2"

    private fun person(
        id: String,
        email: String,
        role: Role = Role.CLIENT,
        scoped: Boolean = false,
    ) = User(UserId(id), org1, email, "Person $email", role, "en", false, t0, scoped)

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `accounts keep their scope and role, are found by id, changed, and the team is listed without them`(
        kind: DbKind,
    ) = withDb(kind) {
        users.create(user(), "hash")
        users.create(person(pat, "pat@example.org"), "h")
        users.create(person(ren, "ren@example.org", Role.COLLABORATOR, scoped = true), "h")
        users.create(
            user("00000000-0000-4000-8000-0000000000a2", "rey@rebels.example").copy(role = Role.COLLABORATOR),
            "h",
        )
        users.findById(UserId(ren))!!.scoped shouldBe true
        users.findById(UserId(pat))!!.scoped shouldBe false
        users.findByIds(listOf(UserId(pat), UserId(ren), UserId("nobody"))).keys shouldBe
            setOf(UserId(pat), UserId(ren))
        users.findByIds(emptyList()) shouldBe emptyMap()
        users.listTeam(org1).map { it.email } shouldContainExactly
            listOf("han@rebels.example", "rey@rebels.example")
        users.listTeam(org2) shouldBe emptyList()
        users.update(users.findById(UserId(pat))!!.copy(role = Role.COLLABORATOR, scoped = true))
        users.findById(UserId(pat))!!.let {
            it.role shouldBe Role.COLLABORATOR
            it.scoped shouldBe true
        }
    }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `members are put once, change role, are listed oldest first and removed`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            val other = shoot()
            shoots.create(s)
            shoots.create(other)
            users.create(person(pat, "pat@example.org"), "h")
            users.create(person(ren, "ren@example.org", Role.COLLABORATOR, scoped = true), "h")
            val share = app.shootbox.domain.ShareRole.CLIENT
            val first = app.shootbox.application.ShootMember(s.id, UserId(pat), share, "Han Solo", t0)
            val second =
                app.shootbox.application.ShootMember(
                    s.id,
                    UserId(ren),
                    app.shootbox.domain.ShareRole.COLLABORATOR,
                    "Han Solo",
                    t0.plusSeconds(5),
                )
            members.put(second)
            members.put(first)
            // already there: only the role changes
            members.put(first.copy(role = app.shootbox.domain.ShareRole.COLLABORATOR))
            members.list(s.id) shouldContainExactly
                listOf(first.copy(role = app.shootbox.domain.ShareRole.COLLABORATOR), second)
            members.find(s.id, UserId(pat))!!.role shouldBe app.shootbox.domain.ShareRole.COLLABORATOR
            members.find(other.id, UserId(pat)) shouldBe null
            members.put(app.shootbox.application.ShootMember(other.id, UserId(ren), share, "Han Solo", t0))
            // only the shoots they work on, not those they review
            members.collaboratorShoots(UserId(ren)) shouldBe setOf(s.id)
            members.collaboratorShoots(UserId(pat)) shouldBe setOf(s.id)
            members.remove(s.id, UserId(pat))
            members.find(s.id, UserId(pat)) shouldBe null
            members.collaboratorShoots(UserId(pat)) shouldBe emptySet()
            members.list(s.id) shouldContainExactly listOf(second)
            // a person is on a shoot once
            shouldThrow<Exception> {
                transaction(this.p.db) {
                    ShootMembers.insert {
                        it[shootId] = s.id.value
                        it[userId] = ren
                        it[role] = "client"
                        it[addedBy] = "x"
                        it[createdAt] = 1L
                    }
                }
            }
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `invitations are stored, found by token, listed while open and changed`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            shoots.create(s)

            fun invitation(
                n: Int,
                expires: Instant = t0.plusSeconds(1000),
            ) = app.shootbox.application.Invitation(
                id = "00000000-0000-4000-8000-%012d".format(7000 + n),
                orgId = org1,
                shootId = s.id,
                email = "guest$n@example.org",
                role = app.shootbox.domain.ShareRole.CLIENT,
                tokenHash = "token-hash-$n",
                invitedBy = "Han Solo",
                invitedById = "00000000-0000-4000-8000-0000000000a1",
                message = if (n == 1) "Welcome, zażółć 🙂" else null,
                claimSessionId = if (n == 2) "00000000-0000-4000-8000-000000009501" else null,
                createdAt = t0.plusSeconds(n.toLong()),
                expiresAt = expires,
                acceptedAt = null,
                revokedAt = null,
            )
            val a = invitation(1)
            val b = invitation(2)
            val c = invitation(3)
            val d = invitation(4, expires = t0.plusSeconds(10))
            val e = invitation(5)
            listOf(c, a, e, d, b).forEach { invitations.create(it) }
            invitations.find(a.id) shouldBe a
            invitations.find(b.id) shouldBe b
            invitations.findByTokenHash("token-hash-3") shouldBe c
            invitations.findByTokenHash("nope") shouldBe null
            invitations.listOpen(s.id, t0.plusSeconds(100)).map { it.id } shouldContainExactly
                listOf(a.id, b.id, c.id, e.id)
            invitations.update(a.copy(acceptedAt = t0.plusSeconds(50)))
            invitations.update(b.copy(revokedAt = t0.plusSeconds(50)))
            invitations.update(c.copy(role = app.shootbox.domain.ShareRole.COLLABORATOR))
            invitations.find(a.id)!!.acceptedAt shouldBe t0.plusSeconds(50)
            invitations.find(b.id)!!.revokedAt shouldBe t0.plusSeconds(50)
            invitations.listOpen(s.id, t0.plusSeconds(100)).map { it.id to it.role } shouldContainExactly
                listOf(c.id to app.shootbox.domain.ShareRole.COLLABORATOR, e.id to app.shootbox.domain.ShareRole.CLIENT)
            invitations.listOpen(shoot().also { shoots.create(it) }.id, t0) shouldBe emptyList()
            shouldThrow<Exception> { invitations.create(invitation(9).copy(tokenHash = "token-hash-3")) }
            // purging the shoot takes its people and invitations with it
            shoots.purge(org1, s.id)
            invitations.find(c.id) shouldBe null
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `guest sessions are listed for a shoot, claimed by an account and ended`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            val other = shoot()
            shoots.create(s)
            shoots.create(other)
            users.create(person(pat, "pat@example.org"), "h")
            val l = link(s.id, 1)
            val o = link(other.id, 2)
            shares.create(l)
            shares.create(o)

            fun session(
                n: Int,
                link: app.shootbox.application.ShareLink,
                expires: Instant = t0.plusSeconds(1000),
            ) = app.shootbox.application.GuestSession(
                "00000000-0000-4000-8000-%012d".format(9600 + n),
                link.id,
                "session-hash-$n",
                "Guest $n",
                t0.plusSeconds(n.toLong()),
                expires,
            )
            val a = session(1, l)
            val b = session(2, l)
            val gone = session(3, l, expires = t0.plusSeconds(5))
            val elsewhere = session(4, o)
            listOf(b, a, gone, elsewhere).forEach { shares.createSession(it) }
            shares.listSessions(s.id, t0.plusSeconds(100)) shouldContainExactly listOf(a, b)
            shares.findSessionById(a.id) shouldBe a
            shares.findSessionById("nope") shouldBe null
            shares.bindSession(a.id, pat)
            shares.findSessionById(a.id)!!.userId shouldBe pat
            shares.findSession("session-hash-1")!!.userId shouldBe pat
            shares.findSessionById(b.id)!!.userId shouldBe null
            shares.deleteSession(b.id)
            shares.listSessions(s.id, t0.plusSeconds(100)).map { it.id } shouldContainExactly listOf(a.id)
            shares.listSessions(other.id, t0.plusSeconds(100)).map { it.id } shouldContainExactly listOf(elsewhere.id)
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `what a guest marked and wrote goes to the account, and the newer of two marks stays`(kind: DbKind) =
        withDb(kind) {
            val s = shoot()
            shoots.create(s)
            val a = newAsset(s.id, 1)
            val b = newAsset(s.id, 2)
            val c = newAsset(s.id, 3)
            listOf(a, b, c).forEach { assets.create(it) }
            val guest = "00000000-0000-4000-8000-0000000000b1"
            val account = pat
            // a: both marked, the guest later; b: both, the account later; c: only the guest
            reviews.save(guest, rec(a, 1, 5, at = t0.plusSeconds(20)), 0) shouldBe true
            reviews.save(account, rec(a, 1, 2, at = t0.plusSeconds(10)), 0) shouldBe true
            reviews.save(guest, rec(b, 1, 1, at = t0.plusSeconds(10)), 0) shouldBe true
            reviews.save(account, rec(b, 1, 4, at = t0.plusSeconds(20)), 0) shouldBe true
            reviews.save(guest, rec(c, 1, 3, app.shootbox.domain.ColorLabel.RED, liked = true, at = t0), 0) shouldBe
                true
            reviews.moveActor(guest, account) shouldBe 3
            reviews
                .find(a.id, account)!!
                .state.stars.value shouldBe 5
            reviews
                .find(b.id, account)!!
                .state.stars.value shouldBe 4
            reviews.find(c.id, account)!!.state.labels shouldBe setOf(app.shootbox.domain.ColorLabel.RED)
            listOf(a, b, c).forEach { reviews.find(it.id, guest) shouldBe null }
            // the photographer's view counts one person for each photo
            reviews.rollups(listOf(a.id, b.id, c.id)).mapValues { it.value.ratedBy } shouldBe
                mapOf(a.id to 1, b.id to 1, c.id to 1)
            reviews.rollups(listOf(a.id)).getValue(a.id).stars shouldBe 5
            reviews.moveActor(guest, account) shouldBe 0

            comments.create(comment(a, 1))
            comments.create(comment(b, 2).copy(author = author(id = "00000000-0000-4000-8000-0000000000b9")))
            comments.moveAuthor(guest, account) shouldBe 1
            comments.find(comment(a, 1).id)!!.author.id shouldBe account
            comments.find(comment(b, 2).id)!!.author.id shouldBe "00000000-0000-4000-8000-0000000000b9"
            val note =
                app.shootbox.domain.Annotation(
                    "00000000-0000-4000-8000-000000008601",
                    a.id,
                    1,
                    author(),
                    app.shootbox.domain.Shape(
                        app.shootbox.domain.ShapeType.PIN,
                        listOf(app.shootbox.domain.Point(0.5, 0.5)),
                    ),
                    null,
                    null,
                    t0,
                )
            annotations.create(note)
            annotations.moveAuthor(guest, account) shouldBe 1
            annotations.find(note.id)!!.author.id shouldBe account
        }

    // ---- the team ----

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `disabled people are left out of the team unless asked for, and can be enabled again`(kind: DbKind) =
        withDb(kind) {
            users.create(user(), "h")
            users.create(person("00000000-0000-4000-8000-0000000000d1", "rey@example.org", Role.COLLABORATOR), "h")
            users.create(person("00000000-0000-4000-8000-0000000000d2", "client@example.org"), "h")
            val rey = users.findById(UserId("00000000-0000-4000-8000-0000000000d1"))!!
            users.update(rey.copy(disabled = true, role = Role.ADMIN))
            users.findById(rey.id)!!.let {
                it.disabled shouldBe true
                it.role shouldBe Role.ADMIN
            }
            users.listTeam(org1).map { it.email } shouldContainExactly listOf("han@rebels.example")
            users.listTeam(org1, includeDisabled = true).map { it.email } shouldContainExactly
                listOf("han@rebels.example", "rey@example.org")
            users.update(users.findById(rey.id)!!.copy(disabled = false))
            users.listTeam(org1).map { it.email } shouldContainExactly listOf("han@rebels.example", "rey@example.org")
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `team invitations are stored, found by token, listed while open and changed`(kind: DbKind) =
        withDb(kind) {
            fun invitation(
                n: Int,
                org: OrgId = org1,
                expires: Instant = t0.plusSeconds(1000),
            ) = app.shootbox.application.TeamInvitation(
                id = "00000000-0000-4000-8000-%012d".format(7500 + n),
                orgId = org,
                email = "team$n@example.org",
                role = if (n % 2 == 0) Role.ADMIN else Role.COLLABORATOR,
                tokenHash = "team-token-$n",
                invitedBy = "Han Solo",
                invitedById = "00000000-0000-4000-8000-0000000000a1",
                createdAt = t0.plusSeconds(n.toLong()),
                expiresAt = expires,
                acceptedAt = null,
                revokedAt = null,
            )
            val a = invitation(1)
            val b = invitation(2)
            val c = invitation(3)
            val old = invitation(4, expires = t0.plusSeconds(10))
            val other = invitation(5, org = org2)
            listOf(c, a, other, old, b).forEach { teamInvitations.create(it) }
            teamInvitations.find(b.id) shouldBe b
            teamInvitations.findByTokenHash("team-token-3") shouldBe c
            teamInvitations.findByTokenHash("nope") shouldBe null
            teamInvitations.listOpen(org1, t0.plusSeconds(100)).map { it.id } shouldContainExactly
                listOf(a.id, b.id, c.id)
            teamInvitations.listOpen(org2, t0.plusSeconds(100)).map { it.id } shouldContainExactly listOf(other.id)
            teamInvitations.update(a.copy(acceptedAt = t0.plusSeconds(50)))
            teamInvitations.update(b.copy(revokedAt = t0.plusSeconds(50)))
            teamInvitations.listOpen(org1, t0.plusSeconds(100)).map { it.id } shouldContainExactly listOf(c.id)
            teamInvitations.find(a.id)!!.acceptedAt shouldBe t0.plusSeconds(50)
            shouldThrow<Exception> { teamInvitations.create(invitation(9).copy(tokenHash = "team-token-3")) }
        }

    // ---- the inbox ----

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `the inbox holds open client comments and selections that nobody dealt with`(kind: DbKind) =
        withDb(kind) {
            val s1 = shoot("Summer")
            val s2 = shoot("Autumn")
            val other = shoot("Other", org = org2)
            listOf(s1, s2, other).forEach { shoots.create(it) }
            val a1 = newAsset(s1.id, 1)
            val a2 = newAsset(s2.id, 2)
            val a3 = newAsset(other.id, 3)
            listOf(a1, a2, a3).forEach { assets.create(it) }
            val team =
                author(app.shootbox.domain.AuthorKind.USER, "00000000-0000-4000-8000-0000000000a1", "Han Solo", false)
            listOf(
                comment(a1, 1, "first"),
                comment(a1, 2, "answered").copy(resolved = true),
                comment(a1, 3, "ours").copy(author = team),
                comment(a2, 4, "second"),
                comment(a3, 5, "elsewhere"),
            ).forEach { comments.create(it) }

            fun selection(
                n: Int,
                shoot: Shoot,
                org: OrgId = org1,
            ) = AuditEntry(
                "00000000-0000-4000-8000-%012d".format(9000 + n),
                org,
                shoot.id,
                "Leia O.",
                "selection.sent",
                mapOf("files" to "${n * 10}"),
                t0.plusSeconds(n.toLong()),
                "00000000-0000-4000-8000-0000000000b1",
                app.shootbox.application.ActorKind.CLIENT,
            )
            listOf(selection(1, s1), selection(2, s2), selection(3, other, org2)).forEach { audit.record(it) }
            audit.record(selection(4, s1).copy(id = "00000000-0000-4000-8000-000000009999", action = "guest.joined"))

            inbox.openComments(org1, null, 10).map { it.text } shouldContainExactly listOf("second", "first")
            inbox.openComments(org1, null, 10).first().let {
                it.author shouldBe "Lando C."
                it.assetName shouldBe a2.filename
                it.shootName shouldBe "Autumn"
                it.at shouldBe t0.plusSeconds(4)
            }
            inbox.openComments(org1, null, 1).map { it.text } shouldContainExactly listOf("second")
            inbox.openComments(org1, setOf(s1.id), 10).map { it.text } shouldContainExactly listOf("first")
            inbox.countOpenComments(org1, null) shouldBe 2
            inbox.countOpenComments(org1, setOf(s2.id)) shouldBe 1
            inbox.countOpenComments(org2, null) shouldBe 1

            inbox.openSelections(org1, null, 10).map { it.files } shouldContainExactly listOf(20, 10)
            inbox.openSelections(org1, null, 10).first().let {
                it.client shouldBe "Leia O."
                it.shootName shouldBe "Autumn"
            }
            inbox.countOpenSelections(org1, setOf(s1.id)) shouldBe 1
            inbox.countOpenSelections(org2, null) shouldBe 1

            val one = selection(1, s1).id
            inbox.finish(org1, setOf(s2.id), one, "u", t0) shouldBe Finished.NOT_FOUND
            inbox.finish(org2, null, one, "u", t0) shouldBe Finished.NOT_FOUND
            inbox.finish(org1, null, "00000000-0000-4000-8000-000000009999", "u", t0) shouldBe Finished.NOT_FOUND
            inbox.finish(org1, null, one, "u", t0) shouldBe Finished.DONE
            inbox.finish(org1, null, one, "v", t0.plusSeconds(5)) shouldBe Finished.ALREADY
            inbox.openSelections(org1, null, 10).map { it.files } shouldContainExactly listOf(20)
            inbox.countOpenSelections(org1, null) shouldBe 1
        }

    // ---- collections ----

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `collections belong to an organization, have unique names and can be renamed and deleted`(kind: DbKind) =
        withDb(kind) {
            val c = PhotoCollection("00000000-0000-4000-8000-000000009001", org1, "Best", "u", t0, t0)
            val d =
                PhotoCollection(
                    "00000000-0000-4000-8000-000000009002",
                    org1,
                    "More",
                    "u",
                    t0.plusSeconds(1),
                    t0.plusSeconds(1),
                )
            collections.create(c)
            collections.create(d)
            collections.find(org1, c.id) shouldBe c
            collections.find(org2, c.id) shouldBe null
            collections.nameTaken(org1, "BEST") shouldBe true
            collections.nameTaken(org1, "best", exceptId = c.id) shouldBe false
            collections.nameTaken(org2, "Best") shouldBe false
            shouldThrow<Exception> {
                collections.create(c.copy(id = "00000000-0000-4000-8000-000000009003", name = "best"))
            }
            collections.list(org1).map { it.collection.name } shouldContainExactly listOf("More", "Best")
            collections.list(org2) shouldBe emptyList()
            collections.rename(c.copy(name = "Better", updatedAt = t0.plusSeconds(70)))
            collections.find(org1, c.id)!!.name shouldBe "Better"
            collections.nameTaken(org1, "best") shouldBe false
            collections.list(org1).map { it.collection.name } shouldContainExactly listOf("Better", "More")
            collections.delete(org2, c.id)
            collections.find(org1, c.id)!!.name shouldBe "Better"
            collections.delete(org1, c.id)
            collections.find(org1, c.id) shouldBe null
            collections.find(org1, d.id) shouldNotBe null
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `collections hold photos of different shoots, count them and find them again`(kind: DbKind) =
        withDb(kind) {
            val s1 = shoot("Summer")
            val s2 = shoot("Autumn")
            val other = shoot("Other", org = org2)
            listOf(s1, s2, other).forEach { shoots.create(it) }
            val a1 = newAsset(s1.id, 1)
            val a2 = newAsset(s1.id, 2)
            val b1 = newAsset(s2.id, 3, kind = app.shootbox.domain.AssetKind.VIDEO, name = "CLIP_3.mp4")
            val busy = newAsset(s2.id, 4).copy(state = app.shootbox.domain.AssetState.PROCESSING)
            val x1 = newAsset(other.id, 5)
            listOf(a1, a2, b1, busy, x1).forEach { assets.create(it) }
            val c = PhotoCollection("00000000-0000-4000-8000-000000009001", org1, "Best", "u", t0, t0)
            val d =
                PhotoCollection(
                    "00000000-0000-4000-8000-000000009002",
                    org1,
                    "More",
                    "u",
                    t0.plusSeconds(1),
                    t0.plusSeconds(1),
                )
            collections.create(c)
            collections.create(d)
            collectionItems.existing(org1, listOf(a1.id.value, x1.id.value, "nope")) shouldBe setOf(a1.id.value)
            collectionItems.addPhotos(
                c.id,
                listOf(a1.id.value, b1.id.value, busy.id.value),
                t0.plusSeconds(10),
            ) shouldBe
                3
            collectionItems.addPhotos(c.id, listOf(a1.id.value, a2.id.value), t0.plusSeconds(20)) shouldBe 1
            collectionItems.addPhotos(c.id, listOf(a1.id.value), t0.plusSeconds(30)) shouldBe 0

            val sum = collections.summary(org1, c.id)!!
            sum.photoCount shouldBe 4
            sum.shootCount shouldBe 2
            // the cover has the newest photos that are ready
            sum.coverAssetIds.first() shouldBe a2.id
            sum.coverAssetIds.toSet() shouldBe setOf(a1.id, a2.id, b1.id)
            sum.collection.updatedAt shouldBe t0.plusSeconds(20)
            collections.summary(org2, c.id) shouldBe null
            collections.list(org1).map { it.collection.name } shouldContainExactly listOf("Best", "More")
            collections.list(org2) shouldBe emptyList()

            val page = collectionItems.photos(c.id, null, 2)
            page.map { it.assetId } shouldContainExactly listOf(a2.id, page[1].assetId)
            page[0].let {
                it.filename shouldBe a2.filename
                it.shootName shouldBe "Summer"
                it.addedAt shouldBe t0.plusSeconds(20)
            }
            val rest =
                collectionItems.photos(
                    c.id,
                    CollectionPhotoKey(page.last().addedAt, page.last().assetId.value),
                    10,
                )
            (page.map { it.assetId } + rest.map { it.assetId }).toSet() shouldBe setOf(a1.id, a2.id, b1.id, busy.id)
            rest.size shouldBe 2

            collectionItems.containing(org1, a1.id.value).map { it.name } shouldContainExactly listOf("Best")
            collectionItems.containing(org2, a1.id.value) shouldBe emptyList()
            collectionItems.addPhotos(d.id, listOf(a1.id.value), t0.plusSeconds(40))
            collectionItems.containing(org1, a1.id.value).map { it.name } shouldContainExactly listOf("Best", "More")

            collectionItems.removePhoto(c.id, a1.id.value, t0.plusSeconds(50)) shouldBe true
            collectionItems.removePhoto(c.id, a1.id.value, t0.plusSeconds(60)) shouldBe false
            collections.summary(org1, c.id)!!.photoCount shouldBe 3

            collections.delete(org1, c.id)
            collections.find(org1, c.id) shouldBe null
            collectionItems.photos(c.id, null, 10) shouldBe emptyList()
            // the files stay, and so does the other collection
            assets.findById(a1.id) shouldNotBe null
            collections.summary(org1, d.id)!!.photoCount shouldBe 1
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `the proofing files of a collection are the previews of photos and the 720p of clips that are ready`(
        kind: DbKind,
    ) = withDb(kind) {
        val s1 = shoot("Summer")
        shoots.create(s1)
        val photo = newAsset(s1.id, 1)
        val clip = newAsset(s1.id, 2, kind = app.shootbox.domain.AssetKind.VIDEO, name = "CLIP_2.mp4")
        val noPreview = newAsset(s1.id, 3)
        val busy = newAsset(s1.id, 4).copy(state = app.shootbox.domain.AssetState.PROCESSING)
        listOf(photo, clip, noPreview, busy).forEach { assets.create(it) }

        fun rendition(
            a: app.shootbox.domain.Asset,
            k: app.shootbox.application.RenditionKind,
            key: String,
            revision: Int = 1,
        ) = app.shootbox.application.Rendition(a.id, revision, k, key, 10, 10, "image/jpeg", 5, null)
        val kinds = app.shootbox.application.RenditionKind.entries
        renditions.replace(
            photo.id,
            1,
            listOf(
                rendition(photo, kinds.first { it.wire == "thumb" }, "t/photo"),
                rendition(
                    photo,
                    kinds.first {
                        it.wire ==
                            "preview"
                    },
                    "p/photo",
                ),
            ),
            t0,
        )
        renditions.replace(
            clip.id,
            1,
            listOf(
                rendition(clip, kinds.first { it.wire == "poster" }, "po/clip"),
                rendition(
                    clip,
                    kinds.first {
                        it.wire ==
                            "video-720p"
                    },
                    "v/clip",
                ),
            ),
            t0,
        )
        renditions.replace(
            noPreview.id,
            1,
            listOf(rendition(noPreview, kinds.first { it.wire == "thumb" }, "t/none")),
            t0,
        )
        renditions.replace(busy.id, 1, listOf(rendition(busy, kinds.first { it.wire == "preview" }, "p/busy")), t0)
        val c = PhotoCollection("00000000-0000-4000-8000-000000009001", org1, "Best", "u", t0, t0)
        collections.create(c)
        collectionItems.addPhotos(
            c.id,
            listOf(photo.id.value, clip.id.value, noPreview.id.value, busy.id.value),
            t0.plusSeconds(5),
        )
        collectionItems.proofFiles(c.id).map { Triple(it.filename, it.kind, it.key) }.toSet() shouldBe
            setOf(
                Triple(photo.filename, app.shootbox.domain.AssetKind.PHOTO, "p/photo"),
                Triple("CLIP_2.mp4", app.shootbox.domain.AssetKind.VIDEO, "v/clip"),
            )
    }
}

private infix fun Any?.shouldNotBe(other: Any?) {
    (this != other) shouldBe true
}
