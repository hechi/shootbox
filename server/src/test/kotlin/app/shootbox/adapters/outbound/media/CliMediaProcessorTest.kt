// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.media

import app.shootbox.adapters.inbound.http.TestFiles
import app.shootbox.adapters.outbound.storage.LocalStorage
import app.shootbox.application.RenditionKind
import app.shootbox.domain.Asset
import app.shootbox.domain.AssetId
import app.shootbox.domain.AssetKind
import app.shootbox.domain.AssetState
import app.shootbox.domain.ShootId
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.awt.color.ColorSpace
import java.awt.color.ICC_Profile
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import javax.imageio.ImageIO

/** Runs the real vips and ffmpeg tools. They must be installed, as in CI. */
class CliMediaProcessorTest {
    @TempDir
    lateinit var dir: Path

    private val storage by lazy { LocalStorage(dir.resolve("files")) }
    private val processor by lazy { CliMediaProcessor(storage) }
    private val shoot = ShootId("00000000-0000-4000-8000-000000000001")

    private fun asset(
        n: Int,
        bytes: ByteArray,
        kind: AssetKind,
        mime: String,
    ): Asset {
        val id = AssetId("00000000-0000-4000-8000-%012d".format(n))
        val key = "originals/${shoot.value}/${id.value}/1"
        storage.write(key, bytes.inputStream(), Long.MAX_VALUE)
        return Asset(
            id,
            shoot,
            kind,
            "f",
            AssetState.PROCESSING,
            mime,
            bytes.size.toLong(),
            originalKey = key,
            createdAt = Instant.now(),
        )
    }

    private fun read(key: String) = storage.open(key).use { it.readAllBytes() }

    private fun image(key: String) = ImageIO.read(read(key).inputStream())

    @Test
    fun `a large photo gets a thumbnail and a preview and the original is untouched`() {
        val original = TestFiles.jpeg(3000, 2000)
        val a = asset(1, original, AssetKind.PHOTO, "image/jpeg")
        val r = processor.process(a)

        r.width shouldBe 3000
        r.height shouldBe 2000
        val thumb = r.renditions.single { it.kind == RenditionKind.THUMB }
        val preview = r.renditions.single { it.kind == RenditionKind.PREVIEW }
        (thumb.width to thumb.height) shouldBe (400 to 267)
        (preview.width to preview.height) shouldBe (2048 to 1365)
        image(thumb.key).width shouldBe 400
        image(preview.key).width shouldBe 2048
        thumb.mimeType shouldBe "image/jpeg"
        thumb.key shouldBe "renditions/${shoot.value}/${a.id.value}/1/thumb.jpg"
        read(a.originalKey!!).contentEquals(original) shouldBe true
    }

    @Test
    fun `a small photo is not enlarged`() {
        val r = processor.process(asset(2, TestFiles.jpeg(300, 200), AssetKind.PHOTO, "image/jpeg"))
        r.renditions.single { it.kind == RenditionKind.PREVIEW }.let { (it.width to it.height) shouldBe (300 to 200) }
        r.renditions.single { it.kind == RenditionKind.THUMB }.let { (it.width to it.height) shouldBe (300 to 200) }
    }

    @Test
    fun `the embedded ICC profile survives in the renditions`() {
        val profile = ICC_Profile.getInstance(ColorSpace.CS_LINEAR_RGB).data
        val expected = IccReader.description(profile)
        expected shouldNotBe null
        val a = asset(3, TestFiles.jpegWithProfile(profile, 1600, 1000), AssetKind.PHOTO, "image/jpeg")
        val r = processor.process(a)
        r.colorProfile shouldBe expected
        r.renditions.forEach { rend ->
            rend.colorProfile shouldBe expected
            IccReader.descriptionFromJpeg(read(rend.key)) shouldBe expected
        }
    }

    @Test
    fun `a photo without a profile has none`() {
        processor.process(asset(4, TestFiles.jpeg(800, 600), AssetKind.PHOTO, "image/jpeg")).colorProfile shouldBe null
    }

    @Test
    fun `png input becomes jpeg renditions`() {
        val r = processor.process(asset(5, TestFiles.png(), AssetKind.PHOTO, "image/png"))
        r.renditions.all { it.mimeType == "image/jpeg" } shouldBe true
        (r.width to r.height) shouldBe (40 to 30)
    }

    @Test
    fun `a corrupt image fails with a short message and leaves no scratch files`() {
        val broken = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(200) { 7 }
        val e = shouldThrow<MediaException> { processor.process(asset(6, broken, AssetKind.PHOTO, "image/jpeg")) }
        e.message!!.length shouldBe e.message!!.length.coerceAtMost(400)
        Files.list(dir.resolve("files/.tmp")).use { it.count() } shouldBe 0
    }

    @Test
    fun `a clip gets a poster, a thumbnail and a 720p transcode`() {
        val mp4 = TestFiles.mp4()
        val a = asset(7, mp4, AssetKind.VIDEO, "video/mp4")
        val r = processor.process(a)
        (r.width to r.height) shouldBe (320 to 180)
        (r.durationMs!! in 900..1200) shouldBe true
        r.renditions.map { it.kind }.toSet() shouldBe
            setOf(RenditionKind.POSTER, RenditionKind.THUMB, RenditionKind.VIDEO_720P)
        val poster = r.renditions.single { it.kind == RenditionKind.POSTER }
        (poster.width to poster.height) shouldBe (320 to 180)
        image(poster.key).width shouldBe 320
        val video = r.renditions.single { it.kind == RenditionKind.VIDEO_720P }
        video.mimeType shouldBe "video/mp4"
        (video.width to video.height) shouldBe (320 to 180)
        read(video.key).copyOfRange(4, 8).toString(Charsets.US_ASCII) shouldBe "ftyp"
        read(a.originalKey!!).contentEquals(mp4) shouldBe true
    }

    @Test
    fun `a tool that runs too long is stopped`() {
        val script = dir.resolve("slow.sh")
        Files.writeString(script, "#!/bin/sh\nsleep 30\n")
        script.toFile().setExecutable(true)
        val slow =
            CliMediaProcessor(
                storage,
                MediaTools(vipsthumbnail = script.toString(), imageTimeout = Duration.ofSeconds(1)),
            )
        val started = System.nanoTime()
        val e =
            shouldThrow<MediaException> {
                slow.process(
                    asset(8, TestFiles.jpeg(100, 100), AssetKind.PHOTO, "image/jpeg"),
                )
            }
        e.message!! shouldContain "timed out"
        ((System.nanoTime() - started) / 1_000_000_000 < 10) shouldBe true
    }

    @Test
    fun `a missing tool is a media failure, not a crash`() {
        val none = CliMediaProcessor(storage, MediaTools(vipsthumbnail = "/nonexistent/vipsthumbnail"))
        shouldThrow<Exception> { none.process(asset(9, TestFiles.jpeg(100, 100), AssetKind.PHOTO, "image/jpeg")) }
    }

    @Test
    fun `an asset without an original cannot be processed`() {
        val a = asset(10, TestFiles.jpeg(10, 10), AssetKind.PHOTO, "image/jpeg").copy(originalKey = null)
        shouldThrow<MediaException> { processor.process(a) }
    }
}
