// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.domain

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.Instant

class CommentRulesTest {
    private fun asset(
        kind: AssetKind,
        durationMs: Long? = null,
    ) = Asset(
        AssetId("a"),
        ShootId("s"),
        kind,
        "f",
        AssetState.READY,
        durationMs = durationMs,
        createdAt = Instant.EPOCH,
    )

    @Test
    fun `a body is trimmed and must be 1 to 4000 characters`() {
        CommentRules.cleanBody("  hello \n").first shouldBe "hello"
        CommentRules.cleanBody(null).second?.code shouldBe "comment.body.required"
        CommentRules.cleanBody("   ").second?.code shouldBe "comment.body.required"
        CommentRules.cleanBody("x".repeat(4000)).second shouldBe null
        CommentRules.cleanBody("x".repeat(4001)).second?.code shouldBe "comment.body.too_long"
    }

    @Test
    fun `a note is optional and at most 1000 characters`() {
        CommentRules.cleanNote(null) shouldBe (null to null)
        CommentRules.cleanNote("  ") shouldBe (null to null)
        CommentRules.cleanNote(" fix ").first shouldBe "fix"
        CommentRules.cleanNote("x".repeat(1001)).second?.code shouldBe "annotation.note.too_long"
    }

    @Test
    fun `a timecode belongs on a clip, inside it, and the range may not run backwards`() {
        val clip = asset(AssetKind.VIDEO, 10_000)
        CommentRules.checkTimecode(Timecode(0), clip) shouldBe null
        CommentRules.checkTimecode(Timecode(1000, 2000), clip) shouldBe null
        CommentRules.checkTimecode(Timecode(1000, 1000), clip) shouldBe null
        CommentRules.checkTimecode(Timecode(10_000), clip) shouldBe null
        CommentRules.checkTimecode(Timecode(10_001), clip)?.code shouldBe "timecode.out_of_range"
        CommentRules.checkTimecode(Timecode(2000, 1000), clip)?.code shouldBe "timecode.invalid"
        CommentRules.checkTimecode(Timecode(-1), clip)?.code shouldBe "timecode.invalid"
        CommentRules.checkTimecode(Timecode(5), asset(AssetKind.VIDEO, null)) shouldBe null
        CommentRules.checkTimecode(Timecode(0), asset(AssetKind.PHOTO))?.code shouldBe "timecode.not_video"
    }

    private fun shape(
        type: ShapeType,
        n: Int,
        color: String? = null,
        at: Double = 0.5,
    ) = Shape(type, List(n) { Point(at, at) }, color)

    @Test
    fun `each shape type needs its number of points`() {
        for ((type, ok) in listOf(
            ShapeType.PIN to 1,
            ShapeType.RECT to 2,
            ShapeType.ELLIPSE to 2,
            ShapeType.ARROW to 2,
        )) {
            CommentRules.checkShape(shape(type, ok)) shouldBe emptyList()
            CommentRules.checkShape(shape(type, ok + 1)).single().code shouldBe "annotation.points.count"
            CommentRules.checkShape(shape(type, 0)).single().code shouldBe "annotation.points.count"
        }
        CommentRules.checkShape(shape(ShapeType.FREEHAND, 2)) shouldBe emptyList()
        CommentRules.checkShape(shape(ShapeType.FREEHAND, 2000)) shouldBe emptyList()
        CommentRules.checkShape(shape(ShapeType.FREEHAND, 1)).single().code shouldBe "annotation.points.count"
        CommentRules.checkShape(shape(ShapeType.FREEHAND, 2001)).single().code shouldBe "annotation.points.count"
    }

    @Test
    fun `points must lie inside the image and be real numbers`() {
        CommentRules.checkShape(Shape(ShapeType.PIN, listOf(Point(0.0, 1.0)))) shouldBe emptyList()
        for (bad in listOf(
            Point(-0.01, 0.5),
            Point(0.5, 1.01),
            Point(Double.NaN, 0.5),
            Point(0.5, Double.POSITIVE_INFINITY),
        )) {
            CommentRules.checkShape(Shape(ShapeType.PIN, listOf(bad))).single().code shouldBe "annotation.points.range"
        }
    }

    @Test
    fun `a color is six hex digits with a hash`() {
        CommentRules.checkShape(shape(ShapeType.PIN, 1, "#FFD84d")) shouldBe emptyList()
        for (bad in listOf("red", "#fff", "FFD84D", "#GGD84D", "#FFD84D0", "")) {
            CommentRules.checkShape(shape(ShapeType.PIN, 1, bad)).single().code shouldBe "annotation.color.invalid"
        }
    }
}
