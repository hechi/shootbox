// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.domain

import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class ReviewStateTest {
    private fun applied(r: ApplyResult) = r.shouldBeInstanceOf<ApplyResult.Applied>().state

    @Test
    fun `stars accept 0 to 5 only`() {
        (0..5).forEach { Stars(it).value shouldBe it }
        assertThrows<IllegalArgumentException> { Stars(6) }
        assertThrows<IllegalArgumentException> { Stars(-1) }
    }

    @Test
    fun `there are exactly the five Darktable labels`() {
        ColorLabel.entries.map { it.name } shouldBe listOf("RED", "YELLOW", "GREEN", "BLUE", "PURPLE")
    }

    @Test
    fun `a change updates the given fields and bumps the version`() {
        val s = applied(ReviewState().apply(ReviewChange(stars = Stars(4), labels = setOf(ColorLabel.GREEN)), 0))
        s.stars shouldBe Stars(4)
        s.labels shouldBe setOf(ColorLabel.GREEN)
        s.flag shouldBe null
        s.version shouldBe 1
    }

    @Test
    fun `unchanged fields stay and an empty set clears the labels`() {
        val start = ReviewState(Stars(3), setOf(ColorLabel.RED), Flag.YES, liked = true, version = 5)
        val s = applied(start.apply(ReviewChange(labels = emptySet()), 5))
        s.stars shouldBe Stars(3)
        s.labels shouldBe emptySet()
        s.flag shouldBe Flag.YES
        s.liked shouldBe true
        s.version shouldBe 6
    }

    @Test
    fun `setting the same values again is a no-op`() {
        val start = ReviewState(Stars(2), setOf(ColorLabel.BLUE), version = 7)
        val s = applied(start.apply(ReviewChange(stars = Stars(2), labels = setOf(ColorLabel.BLUE)), 7))
        s shouldBe start
    }

    @Test
    fun `a photo can carry several labels, kept in the order of the enum`() {
        val s =
            applied(
                ReviewState().apply(
                    ReviewChange(labels = setOf(ColorLabel.PURPLE, ColorLabel.RED, ColorLabel.BLUE)),
                    0,
                ),
            )
        s.labels.toList() shouldBe listOf(ColorLabel.RED, ColorLabel.BLUE, ColorLabel.PURPLE)
        s.isMarked() shouldBe true
    }

    @Test
    fun `labels replace the whole set and leaving them out keeps them`() {
        val start = ReviewState(Stars(1), setOf(ColorLabel.RED, ColorLabel.GREEN), version = 2)
        applied(start.apply(ReviewChange(labels = setOf(ColorLabel.GREEN, ColorLabel.YELLOW)), 2)).labels shouldBe
            setOf(ColorLabel.YELLOW, ColorLabel.GREEN)
        applied(start.apply(ReviewChange(stars = Stars(4)), 2)).labels shouldBe setOf(ColorLabel.RED, ColorLabel.GREEN)
    }

    @Test
    fun `the same labels in another order are no change`() {
        val start = ReviewState(labels = setOf(ColorLabel.RED, ColorLabel.BLUE), version = 3)
        applied(start.apply(ReviewChange(labels = setOf(ColorLabel.BLUE, ColorLabel.RED)), 3)) shouldBe start
    }

    @Test
    fun `a state with labels only counts as marked, and none does not`() {
        ReviewState(labels = setOf(ColorLabel.YELLOW)).isMarked() shouldBe true
        ReviewState().isMarked() shouldBe false
    }

    @Test
    fun `a change based on an old version is a conflict`() {
        val remote = ReviewState(Stars(5), version = 9)
        val r = remote.apply(ReviewChange(stars = Stars(1)), baseVersion = 8)
        r.shouldBeInstanceOf<ApplyResult.Conflict>().remote shouldBe remote
    }

    @Test
    fun `prefer local overrides a newer server version`() {
        val remote = ReviewState(Stars(5), version = 9)
        val s = applied(remote.apply(ReviewChange(stars = Stars(1)), 8, Resolution.PREFER_LOCAL))
        s.stars shouldBe Stars(1)
        s.version shouldBe 10
    }

    @Test
    fun `prefer remote reports the conflict and keeps the server state`() {
        val remote = ReviewState(Stars(5), version = 9)
        remote
            .apply(ReviewChange(stars = Stars(1)), 8, Resolution.PREFER_REMOTE)
            .shouldBeInstanceOf<ApplyResult.Conflict>()
    }
}
