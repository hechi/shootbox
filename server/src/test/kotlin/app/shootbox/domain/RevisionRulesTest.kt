// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.domain

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.Instant

class RevisionRulesTest {
    @Test
    fun `label and note are trimmed, optional and limited`() {
        RevisionRules.cleanLabel(null) shouldBe (null to null)
        RevisionRules.cleanLabel("   ") shouldBe (null to null)
        RevisionRules.cleanLabel(" Retouched ").first shouldBe "Retouched"
        RevisionRules.cleanLabel("x".repeat(100)).second shouldBe null
        RevisionRules.cleanLabel("x".repeat(101)).second?.code shouldBe "revision.label.too_long"
        RevisionRules.cleanNote("x".repeat(1000)).second shouldBe null
        RevisionRules.cleanNote("x".repeat(1001)).let {
            it.second?.field shouldBe "note"
            it.second?.code shouldBe "revision.note.too_long"
        }
    }

    @Test
    fun `an asset shows the facts of the revision it is moved to and keeps its identity`() {
        val asset =
            Asset(
                AssetId("a"),
                ShootId("s"),
                AssetKind.PHOTO,
                "IMG_1.jpg",
                AssetState.READY,
                "image/jpeg",
                100,
                600,
                400,
                null,
                "sRGB",
                null,
                1,
                "originals/s/a/1",
                "aaa",
                "Han",
                Instant.EPOCH,
            )
        val revision =
            Revision(
                asset.id,
                2,
                "Cropped",
                null,
                "IMG_1_crop.png",
                RevisionState.READY,
                false,
                null,
                null,
                "Han",
                Instant.EPOCH,
                true,
                true,
                emptyList(),
                "originals/s/a/2",
                "image/png",
                90,
                "bbb",
                500,
                300,
                null,
                "AdobeRGB",
            )
        asset.atRevision(revision).let {
            it.id shouldBe asset.id
            it.filename shouldBe "IMG_1.jpg"
            it.currentRevision shouldBe 2
            it.originalKey shouldBe "originals/s/a/2"
            it.mimeType shouldBe "image/png"
            it.size shouldBe 90
            it.sha256 shouldBe "bbb"
            it.width shouldBe 500
            it.height shouldBe 300
            it.colorProfile shouldBe "AdobeRGB"
            it.createdBy shouldBe "Han"
        }
        asset.atRevision(revision.copy(mimeType = null, size = null)).let {
            it.mimeType shouldBe "image/jpeg"
            it.size shouldBe 100
        }
    }
}
