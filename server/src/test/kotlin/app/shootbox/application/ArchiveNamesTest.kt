// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.adapters.inbound.http.zipName
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class ArchiveNamesTest {
    @Test
    fun `a name that is taken gets a number before the extension, whatever the case`() {
        val taken = mutableSetOf<String>()
        uniqueName("IMG_1.jpg", taken) shouldBe "IMG_1.jpg"
        uniqueName("img_1.JPG", taken) shouldBe "img_1 (2).JPG"
        uniqueName("IMG_1.jpg", taken) shouldBe "IMG_1 (3).jpg"
        uniqueName("notes", taken) shouldBe "notes"
        uniqueName("notes", taken) shouldBe "notes (2)"
        uniqueName(".hidden", taken) shouldBe ".hidden"
    }

    @Test
    fun `a name cannot make a folder in the ZIP`() {
        val taken = mutableSetOf<String>()
        uniqueName("../../etc/passwd", taken) shouldBe ".._.._etc_passwd"
        uniqueName("a\\b.jpg", taken) shouldBe "a_b.jpg"
        uniqueName("  ", taken) shouldBe "file"
    }

    @Test
    fun `the name of the ZIP is safe in a header`() {
        zipName("Summer campaign") shouldBe "Summer campaign.zip"
        val awkward = charArrayOf('"', '\r', '\n').concatToString()
        zipName("Wedding $awkward" + "X: y") shouldBe "Wedding ___X_ y.zip"
        zipName("   ") shouldBe "shoot.zip"
        zipName("x".repeat(300)).length shouldBe 104
    }
}
