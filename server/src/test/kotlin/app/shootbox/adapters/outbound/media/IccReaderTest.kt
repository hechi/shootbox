// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.media

import app.shootbox.adapters.inbound.http.TestFiles
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.jupiter.api.Test
import java.awt.color.ColorSpace
import java.awt.color.ICC_Profile

class IccReaderTest {
    private val srgb = ICC_Profile.getInstance(ColorSpace.CS_sRGB).data
    private val linear = ICC_Profile.getInstance(ColorSpace.CS_LINEAR_RGB).data

    @Test
    fun `reads the description of a real profile`() {
        IccReader.description(srgb) shouldNotBe null
        IccReader.description(srgb)!!.contains("sRGB") shouldBe true
        IccReader.description(linear) shouldNotBe IccReader.description(srgb)
    }

    @Test
    fun `finds a profile embedded in a jpeg`() {
        val jpeg = TestFiles.jpegWithProfile(linear)
        IccReader.profileFromJpeg(jpeg)!!.contentEquals(linear) shouldBe true
        IccReader.descriptionFromJpeg(jpeg) shouldBe IccReader.description(linear)
    }

    @Test
    fun `joins a profile that is split over several chunks`() {
        val big = linear + ByteArray(70_000)
        IccReader.profileFromJpeg(TestFiles.jpegWithProfile(big))!!.size shouldBe big.size
    }

    @Test
    fun `a jpeg without a profile has none`() {
        IccReader.descriptionFromJpeg(TestFiles.jpeg()) shouldBe null
    }

    @Test
    fun `broken input never throws`() {
        listOf(ByteArray(0), byteArrayOf(1, 2, 3), ByteArray(300), srgb.copyOf(50), srgb.copyOf(140)).forEach {
            IccReader.description(it)
            IccReader.profileFromJpeg(it)
        }
        val jpeg = TestFiles.jpegWithProfile(srgb)
        IccReader.descriptionFromJpeg(jpeg.copyOf(60)) shouldBe null
        val corrupt = srgb.copyOf().also { for (i in 128 until 160) it[i] = 0xFF.toByte() }
        IccReader.description(corrupt)
    }
}
