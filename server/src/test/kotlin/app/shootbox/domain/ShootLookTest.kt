// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.domain

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class ShootLookTest {
    private val studio =
        Branding(
            theme = Theme.DARK,
            accentColor = "#112233",
            studioName = "Solo Studio",
            proofingCanvasBrightness = 40,
            showColorProfile = true,
            softProof = true,
            clientsMayChangeTheme = true,
        )

    @Test
    fun `no look and an empty look leave the studio's branding as it is`() {
        studio.withLook(null) shouldBe studio
        studio.withLook(ShootLook()) shouldBe studio
        ShootLook().isEmpty shouldBe true
        ShootLook(galleryTitle = "x").isEmpty shouldBe false
    }

    @Test
    fun `what the gallery sets wins and the rest follows the studio`() {
        val look =
            ShootLook(
                studioName = "Solo Weddings",
                theme = Theme.MARITIME,
                proofingCanvasBrightness = 70,
                showColorProfile = false,
            )
        studio.withLook(look) shouldBe
            studio.copy(
                theme = Theme.MARITIME,
                studioName = "Solo Weddings",
                proofingCanvasBrightness = 70,
                showColorProfile = false,
            )
    }

    @Test
    fun `the accent of the gallery beats the studio's, which beats the theme's own`() {
        studio.withLook(ShootLook(accentColor = "#FF0000")).accentColor shouldBe "#FF0000"
        studio.withLook(ShootLook(theme = Theme.LIGHT)).accentColor shouldBe "#112233"
        Branding().withLook(ShootLook(theme = Theme.LIGHT)).accentColor shouldBe null
    }
}
