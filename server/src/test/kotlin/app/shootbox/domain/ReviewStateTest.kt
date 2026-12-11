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
        val s = applied(ReviewState().apply(ReviewChange(stars = Stars(4), label = Optional.Set(ColorLabel.GREEN)), 0))
        s.stars shouldBe Stars(4)
        s.label shouldBe ColorLabel.GREEN
        s.flag shouldBe null
        s.version shouldBe 1
    }

    @Test
    fun `unchanged fields stay and null clears a label`() {
        val start = ReviewState(Stars(3), ColorLabel.RED, Flag.YES, liked = true, version = 5)
        val s = applied(start.apply(ReviewChange(label = Optional.Set(null)), 5))
        s.stars shouldBe Stars(3)
        s.label shouldBe null
        s.flag shouldBe Flag.YES
        s.liked shouldBe true
        s.version shouldBe 6
    }

    @Test
    fun `setting the same values again is a no-op`() {
        val start = ReviewState(Stars(2), ColorLabel.BLUE, version = 7)
        val s = applied(start.apply(ReviewChange(stars = Stars(2), label = Optional.Set(ColorLabel.BLUE)), 7))
        s shouldBe start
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
