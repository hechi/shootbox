// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.Asset
import app.shootbox.domain.AssetId
import app.shootbox.domain.AssetKind
import app.shootbox.domain.AssetState
import app.shootbox.domain.OrgId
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
    private val jobs = FakeJobs()
    private val processor = FakeProcessor()
    private val audit = RecordingAudit()
    private val clock = MutableClock()
    private val processing =
        MediaProcessing(
            jobs,
            assets,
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
        assets.update(asset.copy(state = AssetState.READY))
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
}
