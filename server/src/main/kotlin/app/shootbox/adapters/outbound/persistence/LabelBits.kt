// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.persistence

import app.shootbox.domain.ColorLabel
import app.shootbox.domain.canonical

/**
 * How a set of color labels is stored: one whole number with a bit for each color (the `labels` columns).
 * The bits are part of the database format and must never change or be reordered.
 */
internal object LabelBits {
    private const val RED = 1
    private const val YELLOW = 2
    private const val GREEN = 4
    private const val BLUE = 8
    private const val PURPLE = 16

    fun bit(label: ColorLabel): Int =
        when (label) {
            ColorLabel.RED -> RED
            ColorLabel.YELLOW -> YELLOW
            ColorLabel.GREEN -> GREEN
            ColorLabel.BLUE -> BLUE
            ColorLabel.PURPLE -> PURPLE
        }

    fun encode(labels: Collection<ColorLabel>): Int = labels.fold(0) { all, label -> all or bit(label) }

    fun decode(bits: Int): Set<ColorLabel> = canonical(ColorLabel.entries.filter { bits and bit(it) != 0 })
}
