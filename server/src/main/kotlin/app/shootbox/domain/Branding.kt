// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.domain

/** The looks a gallery can have for clients. The photographer's own pages stay dark. */
enum class Theme(
    val wire: String,
) {
    DARK("dark"),
    LIGHT("light"),
    LIGHT_GRAY("light-gray"),
    MARITIME("maritime"),
    ;

    companion object {
        fun fromWire(raw: String): Theme? = entries.firstOrNull { it.wire == raw }
    }
}

/**
 * How the galleries of an organization look to clients. [accentColor] and [studioName] are null while the
 * organization has not chosen: the theme's own accent and the name of the organization are used then.
 */
data class Branding(
    val theme: Theme = Theme.DARK,
    val accentColor: String? = null,
    val studioName: String? = null,
    /** How bright the neutral canvas of the proofing theme is, 0 to 100. 50 is mid gray. */
    val proofingCanvasBrightness: Int = DEFAULT_BRIGHTNESS,
    val showColorProfile: Boolean = true,
    /** Stored for later: nothing draws a soft proof yet. */
    val softProof: Boolean = false,
    /** Stored for later: clients have no theme switch yet. */
    val clientsMayChangeTheme: Boolean = false,
) {
    companion object {
        const val DEFAULT_BRIGHTNESS = 50
        const val MAX_NAME = 80
        val ACCENT = Regex("^#[0-9a-fA-F]{6}$")
    }
}
