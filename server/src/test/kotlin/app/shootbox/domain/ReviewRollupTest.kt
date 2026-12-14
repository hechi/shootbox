// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.domain

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.Instant

class ReviewRollupTest {
    private val t0 = Instant.parse("2026-12-12T10:00:00Z")

    private fun pick(
        stars: Int = 0,
        labels: Set<ColorLabel> = emptySet(),
        flag: Flag? = null,
        liked: Boolean = false,
        minutes: Long = 0,
        by: String = "someone",
    ) = Pick(ReviewState(Stars(stars), labels, flag, liked, 1), t0.plusSeconds(minutes * 60), by)

    @Test
    fun `nothing marked is an empty rollup`() {
        ReviewRollup.of(null, emptyList()).let {
            it.stars shouldBe 0
            it.starsAverage shouldBe 0.0
            it.ratedBy shouldBe 0
            it.labels shouldBe emptySet()
            it.flag shouldBe null
            it.likes shouldBe 0
            it.updatedAt shouldBe null
            it.updatedBy shouldBe null
        }
    }

    @Test
    fun `the team's rating wins, else the clients' average, rounded half up`() {
        ReviewRollup.of(pick(stars = 2), listOf(pick(stars = 5), pick(stars = 5))).let {
            it.stars shouldBe 2
            it.starsAverage shouldBe 2.0
            it.ratedBy shouldBe 2 // the clients' ratings are still counted
            it.starsSum shouldBe 10
        }
        ReviewRollup.of(pick(stars = 0), listOf(pick(stars = 4), pick(stars = 5))).let {
            it.stars shouldBe 5 // 4.5 rounds up
            it.starsAverage shouldBe 4.5
        }
        ReviewRollup.of(null, listOf(pick(stars = 4), pick(stars = 3), pick(stars = 3))).stars shouldBe 3 // 3.33
        ReviewRollup.of(null, listOf(pick(stars = 4), pick(stars = 4), pick(stars = 3))).stars shouldBe 4 // 3.67
    }

    @Test
    fun `clients who did not rate do not pull the average down`() {
        val r =
            ReviewRollup.of(
                null,
                listOf(pick(stars = 5), pick(stars = 0, liked = true), pick(labels = setOf(ColorLabel.RED))),
            )
        r.stars shouldBe 5
        r.ratedBy shouldBe 1
        r.starsSum shouldBe 5
    }

    @Test
    fun `the team's flag wins, else the most common of the clients, a tie by the order of the enum`() {
        val clients =
            listOf(
                pick(flag = Flag.NO),
                pick(flag = Flag.YES),
                pick(flag = Flag.NO).copy(by = "other"),
                pick(flag = Flag.YES).copy(by = "third"),
            )
        ReviewRollup.of(pick(flag = Flag.MAYBE), clients).flag shouldBe Flag.MAYBE
        ReviewRollup.of(pick(), clients).flag shouldBe Flag.YES // yes and no tie, yes comes first
    }

    @Test
    fun `the team's labels win, else every color the clients chose`() {
        val clients =
            listOf(
                pick(labels = setOf(ColorLabel.BLUE, ColorLabel.RED)),
                pick(labels = setOf(ColorLabel.BLUE)),
                pick(labels = setOf(ColorLabel.PURPLE)),
            )
        ReviewRollup.of(pick(labels = setOf(ColorLabel.GREEN)), clients).labels shouldBe setOf(ColorLabel.GREEN)
        ReviewRollup.of(pick(), clients).labels.toList() shouldBe
            listOf(ColorLabel.RED, ColorLabel.BLUE, ColorLabel.PURPLE)
        ReviewRollup.of(null, emptyList()).labels shouldBe emptySet()
    }

    @Test
    fun `likes are counted over the team and all clients`() {
        ReviewRollup
            .of(
                pick(liked = true),
                listOf(pick(liked = true), pick(liked = false), pick(liked = true)),
            ).likes shouldBe
            3
        ReviewRollup.of(null, listOf(pick(liked = false))).likes shouldBe 0
    }

    @Test
    fun `the newest mark gives the time and the name`() {
        val r =
            ReviewRollup.of(
                pick(stars = 3, minutes = 5, by = "Han Solo"),
                listOf(pick(stars = 4, minutes = 9, by = "Leia O."), pick(minutes = 1, by = "Lando")),
            )
        r.updatedAt shouldBe t0.plusSeconds(9 * 60)
        r.updatedBy shouldBe "Leia O."
    }
}
