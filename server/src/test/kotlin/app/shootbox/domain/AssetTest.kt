// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.domain

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class AssetTest {
    private fun bytes(vararg b: Int) =
        ByteArray(ContentSniffer.HEADER_BYTES).also { arr ->
            b.forEachIndexed { i, v ->
                arr[i] =
                    v.toByte()
            }
        }

    private fun ascii(
        offset: Int,
        text: String,
    ) = ByteArray(ContentSniffer.HEADER_BYTES).also { text.toByteArray().copyInto(it, offset) }

    private fun sniff(
        header: ByteArray,
        name: String = "x.bin",
    ) = ContentSniffer.sniff(header, name)

    @Test
    fun `jpeg png and tiff by magic bytes`() {
        sniff(bytes(0xFF, 0xD8, 0xFF, 0xE0)) shouldBe FileType(AssetKind.PHOTO, "image/jpeg")
        sniff(bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)) shouldBe FileType(AssetKind.PHOTO, "image/png")
        sniff(bytes(0x49, 0x49, 0x2A, 0x00)) shouldBe FileType(AssetKind.PHOTO, "image/tiff")
        sniff(bytes(0x4D, 0x4D, 0x00, 0x2A)) shouldBe FileType(AssetKind.PHOTO, "image/tiff")
    }

    @Test
    fun `mp4 and quicktime by ftyp box`() {
        val mp4 = ascii(4, "ftyp").also { "isom".toByteArray().copyInto(it, 8) }
        val mov = ascii(4, "ftyp").also { "qt  ".toByteArray().copyInto(it, 8) }
        sniff(mp4) shouldBe FileType(AssetKind.VIDEO, "video/mp4")
        sniff(mov) shouldBe FileType(AssetKind.VIDEO, "video/quicktime")
    }

    @Test
    fun `the extension never decides the type`() {
        sniff(bytes(0xFF, 0xD8, 0xFF), "photo.mp4") shouldBe FileType(AssetKind.PHOTO, "image/jpeg")
        sniff(ascii(0, "MZ"), "photo.jpg") shouldBe null
        sniff(ascii(0, "<?php echo 1;"), "photo.jpg") shouldBe null
        sniff(ascii(0, "<svg xmlns="), "photo.png") shouldBe null
        sniff(ByteArray(0), "empty.jpg") shouldBe null
    }

    @Test
    fun `tiff based raw files need a raw extension, otherwise they are plain tiff`() {
        sniff(bytes(0x49, 0x49, 0x2A, 0x00), "IMG_0001.CR2") shouldBe
            FileType(AssetKind.PHOTO, "image/x-raw", raw = true)
        sniff(bytes(0x4D, 0x4D, 0x00, 0x2A), "DSC_0001.nef") shouldBe
            FileType(AssetKind.PHOTO, "image/x-raw", raw = true)
        sniff(bytes(0x49, 0x49, 0x2A, 0x00), "scan.tif") shouldBe FileType(AssetKind.PHOTO, "image/tiff")
    }

    @Test
    fun `other raw containers`() {
        sniff(ascii(0, "FUJIFILMCCD-RAW 0201"), "DSCF1.RAF")?.raw shouldBe true
        val crx = ascii(4, "ftyp").also { "crx ".toByteArray().copyInto(it, 8) }
        sniff(crx, "IMG.CR3") shouldBe FileType(AssetKind.PHOTO, "image/x-raw", raw = true)
        sniff(bytes(0x49, 0x49, 0x52, 0x4F), "P1.ORF")?.raw shouldBe true
        sniff(bytes(0x49, 0x49, 0x52, 0x4F), "P1.jpg") shouldBe null
    }

    @Test
    fun `heif is refused for now and a video with a raw extension is refused`() {
        val heic = ascii(4, "ftyp").also { "heic".toByteArray().copyInto(it, 8) }
        sniff(heic, "a.heic") shouldBe null
        val mp4 = ascii(4, "ftyp").also { "isom".toByteArray().copyInto(it, 8) }
        sniff(mp4, "clip.cr2") shouldBe null
    }

    @Test
    fun `short headers do not crash`() {
        sniff(byteArrayOf(0xFF.toByte())) shouldBe null
        sniff(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())) shouldBe FileType(AssetKind.PHOTO, "image/jpeg")
    }

    @Test
    fun `filenames lose directories, control characters and leading dots`() {
        Filenames.clean("IMG_0401.jpg") shouldBe "IMG_0401.jpg"
        Filenames.clean("""C:\Users\han\IMG_1.jpg""") shouldBe "IMG_1.jpg"
        Filenames.clean("../../etc/passwd") shouldBe "passwd"
        Filenames.clean("a\u0000b\nc.jpg") shouldBe "abc.jpg"
        Filenames.clean("..hidden.jpg") shouldBe "hidden.jpg"
        Filenames.clean("  Grüße 日本語.jpg ") shouldBe "Grüße 日本語.jpg"
        Filenames.clean("") shouldBe null
        Filenames.clean("../") shouldBe null
        Filenames.clean("...") shouldBe null
        Filenames.clean("a".repeat(256)) shouldBe null
    }
}
