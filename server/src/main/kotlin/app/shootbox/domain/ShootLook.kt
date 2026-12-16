// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.domain

/**
 * What one gallery sets for itself. A field that is null follows the organization's [Branding]; [galleryTitle]
 * follows the name of the shoot. Clients see the result of [Branding.withLook].
 */
data class ShootLook(
    val galleryTitle: String? = null,
    val studioName: String? = null,
    val theme: Theme? = null,
    val accentColor: String? = null,
    val proofingCanvasBrightness: Int? = null,
    val showColorProfile: Boolean? = null,
) {
    val isEmpty: Boolean
        get() =
            galleryTitle == null &&
                studioName == null &&
                theme == null &&
                accentColor == null &&
                proofingCanvasBrightness == null &&
                showColorProfile == null

    companion object {
        const val MAX_TITLE = Shoot.MAX_NAME
    }
}

/** The look of a gallery: what it sets, else what the organization chose. The soft proof switches are the studio's. */
fun Branding.withLook(look: ShootLook?): Branding =
    if (look == null) {
        this
    } else {
        copy(
            theme = look.theme ?: theme,
            accentColor = look.accentColor ?: accentColor,
            studioName = look.studioName ?: studioName,
            proofingCanvasBrightness = look.proofingCanvasBrightness ?: proofingCanvasBrightness,
            showColorProfile = look.showColorProfile ?: showColorProfile,
        )
    }
