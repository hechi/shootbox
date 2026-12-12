// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.Asset
import app.shootbox.domain.AssetId
import app.shootbox.domain.AssetKind
import app.shootbox.domain.AssetState
import app.shootbox.domain.OrgId
import app.shootbox.domain.Revision
import app.shootbox.domain.RevisionState
import app.shootbox.domain.Shoot
import app.shootbox.domain.ShootId
import app.shootbox.domain.ShootMode
import app.shootbox.domain.ShootStatus
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.Duration

class MediaProcessingTest {
    private val assets = FakeAssets()
    private val shoots = FakeShoots()
    private val renditions = FakeRenditions()
    private val revisions = FakeRevisions()
    private val comments = FakeComments()
    private val jobs = FakeJobs()
    private val processor = FakeProcessor()
    private val audit = RecordingAudit()
    private val clock = MutableClock()
    private val processing =
        MediaProcessing(
            jobs,
            assets,
            revisions,
            comments,
            shoots,
            renditions,
            processor,
            audit,
            CountingIds(),
            clock,
            maxAttempts = 3,
            backoff = Duration.ofMinutes(1),
        )
    private val shootId = ShootId("s1")
    private val asset =
        Asset(
            AssetId("a1"),
            shootId,
            AssetKind.PHOTO,
            "IMG.jpg",
            AssetState.PROCESSING,
            "image/jpeg",
            100,
            originalKey = "originals/s1/a1/1",
            createdAt = clock.now,
        )

    init {
        shoots.create(
            Shoot(
                shootId,
                OrgId("org-1"),
                "S",
                null,
                ShootMode.COLLABORATION,
                ShootStatus.DRAFT,
                null,
                createdAt = clock.now,
                updatedAt = clock.now,
            ),
        )
        assets.create(asset)
        revisions.create(firstRevisionOf(asset))
        processing.enqueue(asset)
    }

    @Test
    fun `a job makes the asset ready with dimensions, profile and renditions`() {
        processing.runNext() shouldBe true
        val a = assets.rows.getValue(asset.id)
        a.state shouldBe AssetState.READY
        a.width shouldBe 1200
        a.height shouldBe 800
        a.colorProfile shouldBe "sRGB"
        renditions.rows.size shouldBe 1
        jobs.rows.single().state shouldBe "done"
        audit.entries.single().action shouldBe "asset.processed"
        audit.entries.single().actor shouldBe "system"
        audit.entries.single().orgId shouldBe OrgId("org-1")
    }

    @Test
    fun `nothing queued means nothing to do`() {
        processing.runNext()
        processing.runNext() shouldBe false
    }

    @Test
    fun `a failure is retried with a growing delay`() {
        processor.failWith = IllegalStateException("vips broke")
        processing.runNext() shouldBe true
        jobs.rows.single().apply {
            state shouldBe "queued"
            attempts shouldBe 1
            error shouldBe "vips broke"
        }
        assets.rows.getValue(asset.id).state shouldBe AssetState.PROCESSING
        processing.runNext() shouldBe false // not due yet
        clock.advance(Duration.ofMinutes(1))
        processing.runNext() shouldBe true
        jobs.rows.single().attempts shouldBe 2
        clock.advance(Duration.ofMinutes(1))
        processing.runNext() shouldBe false // second delay is two minutes
        clock.advance(Duration.ofMinutes(1))
        processor.failWith = null
        processing.runNext() shouldBe true
        assets.rows.getValue(asset.id).state shouldBe AssetState.READY
    }

    @Test
    fun `after the last attempt the asset is marked failed and the job stops`() {
        processor.failWith = IllegalStateException("broken file")
        repeat(3) {
            clock.advance(Duration.ofMinutes(10))
            processing.runNext()
        }
        jobs.rows.single().state shouldBe "failed"
        assets.rows.getValue(asset.id).state shouldBe AssetState.FAILED
        audit.entries.single().action shouldBe "asset.processing_failed"
        processor.calls shouldBe 3
        clock.advance(Duration.ofMinutes(10))
        processing.runNext() shouldBe false
    }

    @Test
    fun `a job for a deleted asset is simply completed`() {
        assets.delete(asset.id)
        processing.runNext() shouldBe true
        processor.calls shouldBe 0
        jobs.rows.single().state shouldBe "done"
    }

    @Test
    fun `an asset that is already ready is not processed again`() {
        revisions.update(revisions.find(asset.id, 1)!!.copy(state = RevisionState.READY))
        processing.runNext()
        processor.calls shouldBe 0
    }

    @Test
    fun `recover puts running jobs back`() {
        jobs.claimNext(clock.now)
        jobs.rows.single().state shouldBe "running"
        processing.recover() shouldBe 1
        jobs.rows.single().state shouldBe "queued"
    }

    // ---- revisions ----

    private fun addRevision(
        number: Int,
        resolves: List<String> = emptyList(),
    ): Revision {
        val r =
            firstRevisionOf(asset).copy(
                number = number,
                originalKey = "originals/s1/a1/$number",
                state = RevisionState.PROCESSING,
                width = null,
                height = null,
                resolvesCommentIds = resolves,
            )
        revisions.create(r)
        processing.enqueue(asset, number)
        return r
    }

    private fun finishFirst() {
        processing.runNext()
        assets.rows.getValue(asset.id).currentRevision shouldBe 1
    }

    @Test
    fun `a ready revision becomes the current file of the asset and keeps the first one`() {
        finishFirst()
        addRevision(2)
        processing.runNext() shouldBe true
        assets.rows.getValue(asset.id).let {
            it.currentRevision shouldBe 2
            it.originalKey shouldBe "originals/s1/a1/2"
            it.state shouldBe AssetState.READY
        }
        revisions.find(asset.id, 2)!!.state shouldBe RevisionState.READY
        revisions.find(asset.id, 1)!!.state shouldBe RevisionState.READY
        renditions.rows.keys
            .map { it.second }
            .toSet() shouldBe setOf(1, 2)
        audit.entries.last().data["revision"] shouldBe "2"
    }

    @Test
    fun `a slow older revision never replaces a newer one`() {
        finishFirst()
        addRevision(2)
        addRevision(3)
        // job order: 2 is queued before 3, so run 3 first by claiming through the queue order
        jobs.rows.first { it.revision == 2 }.let { it.runAfter = clock.now.plusSeconds(60) }
        processing.runNext()
        assets.rows.getValue(asset.id).currentRevision shouldBe 3
        clock.advance(Duration.ofMinutes(2))
        processing.runNext()
        assets.rows.getValue(asset.id).currentRevision shouldBe 3
        revisions.find(asset.id, 2)!!.state shouldBe RevisionState.READY
    }

    @Test
    fun `a failing revision is marked failed and the asset keeps its file`() {
        finishFirst()
        addRevision(2)
        processor.failWith = IllegalStateException("bad file")
        repeat(3) {
            clock.advance(Duration.ofMinutes(10))
            processing.runNext()
        }
        revisions.find(asset.id, 2)!!.state shouldBe RevisionState.FAILED
        assets.rows.getValue(asset.id).let {
            it.state shouldBe AssetState.READY
            it.currentRevision shouldBe 1
        }
        audit.entries.last().action shouldBe "asset.processing_failed"
        audit.entries.last().data["revision"] shouldBe "2"
    }

    @Test
    fun `a revision resolves the comments it answers once it is ready`() {
        finishFirst()
        val author = app.shootbox.domain.Author(app.shootbox.domain.AuthorKind.GUEST, "g", "Leia O.", true)

        fun say(id: String) =
            comments.create(app.shootbox.domain.Comment(id, asset.id, 1, author, "x", null, false, clock.now))
        say("c1")
        say("c2")
        say("c3")
        comments.update(comments.rows.getValue("c3").copy(resolved = true))
        addRevision(2, listOf("c1", "c3", "elsewhere"))
        comments.rows.getValue("c1").resolved shouldBe false
        processing.runNext()
        comments.rows.getValue("c1").let {
            it.resolved shouldBe true
            it.resolvedInRevision shouldBe 2
        }
        comments.rows.getValue("c2").resolved shouldBe false
        comments.rows.getValue("c3").resolvedInRevision shouldBe null // it was already resolved by hand
        audit.entries.last().action shouldBe "revision.resolved_comments"
        audit.entries.last().data["count"] shouldBe "1"
    }

    @Test
    fun `a job for a revision that is gone is completed`() {
        finishFirst()
        addRevision(2)
        revisions.delete(asset.id, 2)
        processing.runNext() shouldBe true
        jobs.rows.last().state shouldBe "done"
    }

    @Test
    fun `the first file that is ready becomes the cover of its shoot and stays it`() {
        shoots.rows.getValue(shootId).coverAssetId shouldBe null
        processing.runNext()
        shoots.rows.getValue(shootId).coverAssetId shouldBe asset.id.value
        val second = asset.copy(id = AssetId("a2"), originalKey = "originals/s1/a2/1", filename = "IMG_2.jpg")
        assets.create(second)
        revisions.create(firstRevisionOf(second))
        processing.enqueue(second)
        processing.runNext()
        shoots.rows.getValue(shootId).coverAssetId shouldBe asset.id.value
    }

    @Test
    fun `a file that fails does not become the cover`() {
        processor.failWith = IllegalStateException("broken")
        repeat(3) {
            clock.advance(Duration.ofMinutes(10))
            processing.runNext()
        }
        shoots.rows.getValue(shootId).coverAssetId shouldBe null
    }
}
