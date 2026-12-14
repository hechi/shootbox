// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.ApiScope
import app.shootbox.domain.Asset
import app.shootbox.domain.AssetId
import app.shootbox.domain.AssetKind
import app.shootbox.domain.AssetState
import app.shootbox.domain.ColorLabel
import app.shootbox.domain.Flag
import app.shootbox.domain.Optional
import app.shootbox.domain.OrgId
import app.shootbox.domain.Resolution
import app.shootbox.domain.ReviewChange
import app.shootbox.domain.Role
import app.shootbox.domain.Shoot
import app.shootbox.domain.ShootId
import app.shootbox.domain.ShootMode
import app.shootbox.domain.ShootStatus
import app.shootbox.domain.Stars
import app.shootbox.domain.TEAM_ACTOR
import app.shootbox.domain.ValidationException
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Duration

class ReviewServiceTest {
    private val clock = MutableClock()
    private val assets = FakeAssets()
    private val shoots = FakeShoots()
    private val reviews = FakeReviews(assets)
    private val audit = RecordingAudit()
    private val service = ReviewService(reviews, assets, shoots, audit, CountingIds(), clock)
    private val shootId = ShootId("s1")
    private val org = OrgId("org-1")
    private val han = Principal(testUser(Role.OWNER))
    private val a1 = AssetId("a1")
    private val a2 = AssetId("a2")

    init {
        shoots.create(
            Shoot(
                shootId,
                org,
                "S",
                null,
                ShootMode.COLLABORATION,
                ShootStatus.DRAFT,
                null,
                createdAt = clock.now,
                updatedAt = clock.now,
            ),
        )
        assets.shootOrg[shootId] = org
        listOf(a1 to "IMG_1.jpg", a2 to "IMG_2.jpg").forEach { (id, name) ->
            assets.create(
                Asset(
                    id,
                    shootId,
                    AssetKind.PHOTO,
                    name,
                    AssetState.READY,
                    "image/jpeg",
                    10,
                    sha256 = "h-${id.value}",
                    createdAt = clock.now,
                ),
            )
        }
    }

    private fun stars(n: Int) = ReviewChange(stars = Stars(n))

    private fun req(
        id: AssetId,
        base: Long,
        change: ReviewChange,
    ) = ReviewChangeRequest(id, base, change)

    @Test
    fun `a change is stored with version, author and time and is audited`() {
        val r = service.set(han, a1, stars(4))
        r.state.stars shouldBe Stars(4)
        r.state.version shouldBe 1
        r.updatedBy shouldBe "Han Solo"
        r.updatedAt shouldBe clock.now
        audit.entries.single().action shouldBe "review.changed"
        audit.entries.single().data["asset"] shouldBe "IMG_1.jpg"
        reviews.rows.keys.single() shouldBe (a1 to TEAM_ACTOR)
    }

    @Test
    fun `setting the same value again changes nothing and writes no audit entry`() {
        service.set(han, a1, stars(4))
        clock.advance(Duration.ofMinutes(1))
        val again = service.set(han, a1, stars(4))
        again.state.version shouldBe 1
        again.updatedAt shouldBe clock.now.minus(Duration.ofMinutes(1))
        audit.entries.size shouldBe 1
    }

    @Test
    fun `clearing a never marked asset is a no-op that creates no row`() {
        val r = service.set(han, a1, ReviewChange(labels = emptySet()))
        r.state.version shouldBe 0
        r.updatedAt shouldBe null
        reviews.rows.size shouldBe 0
        audit.entries.size shouldBe 0
    }

    @Test
    fun `several labels are set together and the audit entry names them`() {
        val r = service.set(han, a1, ReviewChange(labels = setOf(ColorLabel.BLUE, ColorLabel.RED)))
        r.state.labels.toList() shouldBe listOf(ColorLabel.RED, ColorLabel.BLUE)
        audit.entries.last().data["fields"] shouldBe "labels:red+blue"
        service.set(han, a1, ReviewChange(labels = emptySet()))
        audit.entries.last().data["fields"] shouldBe "labels:none"
    }

    @Test
    fun `labels and flags can be set and cleared`() {
        service.set(
            han,
            a1,
            ReviewChange(labels = setOf(ColorLabel.RED), flag = Optional.Set(Flag.YES), liked = true),
        )
        val cleared = service.set(han, a1, ReviewChange(labels = emptySet()))
        cleared.state.labels shouldBe emptySet()
        cleared.state.flag shouldBe Flag.YES
        cleared.state.liked shouldBe true
        cleared.state.version shouldBe 2
    }

    @Test
    fun `clients may not mark, collaborators may`() {
        assertThrows<AppException> { service.set(Principal(testUser(Role.CLIENT)), a1, stars(1)) }.kind shouldBe
            FailureKind.FORBIDDEN
        service.set(Principal(testUser(Role.COLLABORATOR)), a1, stars(1)).state.stars shouldBe Stars(1)
    }

    @Test
    fun `another organization and a key limited to other shoots see no asset`() {
        assertThrows<AppException> { service.set(Principal(testUser(org = "org-2")), a1, stars(1)) }.kind shouldBe
            FailureKind.NOT_FOUND
        val limited = Principal(testUser(), setOf(ApiScope.WRITE), setOf(ShootId("other")))
        assertThrows<AppException> { service.set(limited, a1, stars(1)) }.kind shouldBe FailureKind.NOT_FOUND
        assertThrows<AppException> { service.pull(limited, shootId, null, ReviewPullFilter()) }.kind shouldBe
            FailureKind.NOT_FOUND
        assertThrows<AppException> { service.set(han, AssetId("missing"), stars(1)) }.kind shouldBe
            FailureKind.NOT_FOUND
    }

    @Test
    fun `a competing writer is noticed and the change is decided again on the new state`() {
        service.set(han, a1, stars(2))
        var raced = false
        reviews.beforeSave = {
            if (!raced) {
                raced = true
                reviews.beforeSave = null
                // somebody sets a label between our read and our write
                service.set(han, a1, ReviewChange(labels = setOf(ColorLabel.BLUE)))
            }
        }
        val r = service.set(han, a1, stars(5))
        r.state.stars shouldBe Stars(5)
        r.state.labels shouldBe setOf(ColorLabel.BLUE)
        r.state.version shouldBe 3
    }

    @Test
    fun `it gives up with a conflict when writers keep winning`() {
        reviews.beforeSave =
            {
                reviews.rows[a1 to TEAM_ACTOR] =
                    (
                        reviews.rows[a1 to TEAM_ACTOR] ?: ReviewRecord(
                            a1,
                            app.shootbox.domain.ReviewState(version = 0),
                        )
                    ).let {
                        it.copy(
                            state =
                                it.state.copy(
                                    version =
                                        it.state.version + 1,
                                ),
                        )
                    }
            }
        assertThrows<AppException> { service.set(han, a1, stars(3)) }.let {
            it.kind shouldBe FailureKind.CONFLICT
            it.code shouldBe "review.busy"
        }
    }

    @Test
    fun `apply reports a stale change as a conflict and applies the rest`() {
        service.set(han, a1, stars(2))
        val out = service.apply(han, shootId, Resolution.REPORT, listOf(req(a1, 0, stars(5)), req(a2, 0, stars(3))))
        out.conflicts
            .single()
            .remote.state.stars shouldBe Stars(2)
        out.conflicts
            .single()
            .local.assetId shouldBe a1
        out.applied
            .single()
            .state.stars shouldBe Stars(3)
        reviews.rows
            .getValue(a1 to TEAM_ACTOR)
            .state.stars shouldBe Stars(2)
    }

    @Test
    fun `apply with prefer-local overwrites a newer state`() {
        service.set(han, a1, stars(2))
        val out = service.apply(han, shootId, Resolution.PREFER_LOCAL, listOf(req(a1, 0, stars(5))))
        out.conflicts shouldBe emptyList()
        out.applied
            .single()
            .state.stars shouldBe Stars(5)
        out.applied
            .single()
            .state.version shouldBe 2
    }

    @Test
    fun `apply with prefer-remote keeps the server state and hands it back`() {
        service.set(han, a1, stars(2))
        val out =
            service.apply(
                han,
                shootId,
                Resolution.PREFER_REMOTE,
                listOf(req(a1, 0, stars(5)), req(a2, 0, stars(1))),
            )
        out.conflicts shouldBe emptyList()
        out.applied.map { it.state.stars.value } shouldBe listOf(2, 1)
        reviews.rows
            .getValue(a1 to TEAM_ACTOR)
            .state.stars shouldBe Stars(2)
    }

    @Test
    fun `apply with the current version succeeds, the second try with the old version conflicts`() {
        val first = service.apply(han, shootId, Resolution.REPORT, listOf(req(a1, 0, stars(1)))).applied.single()
        service
            .apply(
                han,
                shootId,
                Resolution.REPORT,
                listOf(req(a1, first.state.version, stars(2))),
            ).conflicts shouldBe
            emptyList()
        service
            .apply(
                han,
                shootId,
                Resolution.REPORT,
                listOf(req(a1, first.state.version, stars(3))),
            ).conflicts.size shouldBe
            1
    }

    @Test
    fun `apply is refused as a whole for unknown or repeated assets and too many changes`() {
        val unknown =
            assertThrows<ValidationException> {
                service.apply(
                    han,
                    shootId,
                    Resolution.REPORT,
                    listOf(req(a1, 0, stars(1)), req(AssetId("zz"), 0, stars(1))),
                )
            }
        unknown.errors.map { it.field to it.code } shouldBe listOf("changes[1].assetId" to "review.asset.unknown")
        val dup =
            assertThrows<ValidationException> {
                service.apply(han, shootId, Resolution.REPORT, listOf(req(a1, 0, stars(1)), req(a1, 0, stars(2))))
            }
        dup.errors.single().code shouldBe "review.asset.duplicate"
        val many = List(ReviewService.MAX_CHANGES + 1) { req(a1, 0, stars(1)) }
        assertThrows<ValidationException> {
            service.apply(
                han,
                shootId,
                Resolution.REPORT,
                many,
            )
        }.errors.single().code shouldBe
            "review.changes.too_many"
        reviews.rows.size shouldBe 0
    }

    @Test
    fun `apply refuses an asset of another shoot`() {
        assets.create(
            Asset(AssetId("x"), ShootId("s2"), AssetKind.PHOTO, "X.jpg", AssetState.READY, createdAt = clock.now),
        )
        assertThrows<ValidationException> {
            service.apply(han, shootId, Resolution.REPORT, listOf(req(AssetId("x"), 0, stars(1))))
        }
    }

    @Test
    fun `apply writes one audit entry for the whole call`() {
        service.apply(han, shootId, Resolution.REPORT, listOf(req(a1, 0, stars(1)), req(a2, 0, stars(1))))
        audit.entries.single().let {
            it.action shouldBe "review.applied"
            it.data["changes"] shouldBe "2"
            it.data["changed"] shouldBe "2"
            it.data["conflicts"] shouldBe "0"
        }
    }

    @Test
    fun `pull returns marked assets with file name and hash, filtered, with a cursor that does not skip anything`() {
        service.set(han, a1, stars(5))
        clock.advance(Duration.ofSeconds(5))
        service.set(han, a2, ReviewChange(stars = Stars(2), labels = setOf(ColorLabel.GREEN, ColorLabel.PURPLE)))

        val all = service.pull(han, shootId, null, ReviewPullFilter())
        all.items.map { it.filename } shouldBe listOf("IMG_1.jpg", "IMG_2.jpg")
        all.items.first().contentHash shouldBe "h-a1"
        all.cursorMs shouldBe clock.now.toEpochMilli()

        service.pull(han, shootId, null, ReviewPullFilter(minStars = 3)).items.map { it.filename } shouldBe
            listOf("IMG_1.jpg")
        service
            .pull(
                han,
                shootId,
                null,
                ReviewPullFilter(labels = setOf(ColorLabel.GREEN)),
            ).items
            .map { it.filename } shouldBe
            listOf("IMG_2.jpg")
        // several colors in the filter match any of them
        service
            .pull(
                han,
                shootId,
                null,
                ReviewPullFilter(labels = setOf(ColorLabel.RED, ColorLabel.PURPLE)),
            ).items
            .map {
                it.filename
            } shouldBe listOf("IMG_2.jpg")
        service
            .pull(
                han,
                shootId,
                null,
                ReviewPullFilter(labels = setOf(ColorLabel.RED, ColorLabel.BLUE)),
            ).items shouldBe
            emptyList()
        service.pull(han, shootId, null, ReviewPullFilter(flag = Flag.NO)).items shouldBe emptyList()

        // the newest item may repeat on the next pull, older ones do not
        service.pull(han, shootId, all.cursorMs, ReviewPullFilter()).items.map { it.filename } shouldBe
            listOf("IMG_2.jpg")
        clock.advance(Duration.ofSeconds(1))
        service.set(han, a1, stars(4))
        service.pull(han, shootId, all.cursorMs, ReviewPullFilter()).items.map { it.filename } shouldBe
            listOf("IMG_2.jpg", "IMG_1.jpg")
        service.pull(han, shootId, clock.now.toEpochMilli() + 1, ReviewPullFilter()).let {
            it.items shouldBe emptyList()
            it.cursorMs shouldBe clock.now.toEpochMilli() + 1
        }
    }

    @Test
    fun `clients cannot pull and nothing leaks across organizations`() {
        assertThrows<AppException> {
            service.pull(Principal(testUser(Role.CLIENT)), shootId, null, ReviewPullFilter())
        }.kind shouldBe
            FailureKind.FORBIDDEN
        assertThrows<AppException> {
            service.pull(Principal(testUser(org = "org-2")), shootId, null, ReviewPullFilter())
        }.kind shouldBe
            FailureKind.NOT_FOUND
    }
}
