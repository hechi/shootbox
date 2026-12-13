// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.domain

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class ClientFeedbackTest {
    private fun state(
        stars: Int = 0,
        label: ColorLabel? = null,
        flag: Flag? = null,
        liked: Boolean = false,
    ) = ReviewState(Stars(stars), label, flag, liked, 1)

    @Test
    fun `nobody marked it, so nothing is counted but every color and flag is there`() {
        val f = ClientFeedback.of(emptyList())
        f.average shouldBe 0.0
        f.rated shouldBe 0
        f.likes shouldBe 0
        f.labels.keys shouldBe ColorLabel.entries.toSet()
        f.flags.keys shouldBe Flag.entries.toSet()
        f.labels.values.sum() shouldBe 0
    }

    @Test
    fun `the average is over the clients who rated, to one decimal`() {
        val f = ClientFeedback.of(listOf(state(5), state(4), state(4), state(0, liked = true)))
        f.rated shouldBe 3
        f.average shouldBe 4.3
        f.likes shouldBe 1
    }

    @Test
    fun `each color and each answer is counted by the number of clients who chose it`() {
        val f =
            ClientFeedback.of(
                listOf(
                    state(label = ColorLabel.GREEN, flag = Flag.YES),
                    state(label = ColorLabel.GREEN, flag = Flag.MAYBE),
                    state(label = ColorLabel.RED, flag = Flag.NO),
                    state(),
                ),
            )
        f.labels[ColorLabel.GREEN] shouldBe 2
        f.labels[ColorLabel.RED] shouldBe 1
        f.labels[ColorLabel.BLUE] shouldBe 0
        f.flags[Flag.YES] shouldBe 1
        f.flags[Flag.MAYBE] shouldBe 1
        f.flags[Flag.NO] shouldBe 1
    }
}
