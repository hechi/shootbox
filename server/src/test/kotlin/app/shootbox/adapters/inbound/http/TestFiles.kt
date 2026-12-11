// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO

/** Real files for upload and rendition tests. */
object TestFiles {
    fun jpeg(
        width: Int = 600,
        height: Int = 400,
    ): ByteArray {
        val img = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.paint = java.awt.GradientPaint(0f, 0f, Color(0x8F, 0xCB, 0xE6), 0f, height.toFloat(), Color(0x2A, 0xA0, 0xC2))
        g.fillRect(0, 0, width, height)
        g.dispose()
        return ByteArrayOutputStream().also { ImageIO.write(img, "jpg", it) }.toByteArray()
    }

    fun png(): ByteArray {
        val img = BufferedImage(40, 30, BufferedImage.TYPE_INT_RGB)
        return ByteArrayOutputStream().also { ImageIO.write(img, "png", it) }.toByteArray()
    }

    /** A short H.264 clip made with ffmpeg. */
    fun mp4(): ByteArray {
        val dir: Path = Files.createTempDirectory("clip")
        val out = dir.resolve("clip.mp4")
        val p =
            ProcessBuilder(
                "ffmpeg",
                "-v",
                "error",
                "-f",
                "lavfi",
                "-i",
                "testsrc=duration=1:size=320x180:rate=10",
                "-pix_fmt",
                "yuv420p",
                "-c:v",
                "libx264",
                out.toString(),
            ).redirectErrorStream(true).start()
        p.inputStream.readAllBytes()
        check(p.waitFor() == 0) { "ffmpeg failed" }
        return Files.readAllBytes(out).also { dir.toFile().deleteRecursively() }
    }

    fun sha256(b: ByteArray) =
        java.security.MessageDigest.getInstance("SHA-256").digest(b).joinToString("") {
            "%02x".format(it)
        }
}
