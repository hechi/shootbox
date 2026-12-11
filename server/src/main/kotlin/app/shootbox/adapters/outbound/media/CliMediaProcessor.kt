// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.media

import app.shootbox.adapters.outbound.storage.LocalStorage
import app.shootbox.application.MediaProcessor
import app.shootbox.application.MediaResult
import app.shootbox.application.Rendition
import app.shootbox.application.RenditionKind
import app.shootbox.domain.Asset
import app.shootbox.domain.AssetKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.TimeUnit

private const val IMAGE_MINUTES = 2L
private const val VIDEO_MINUTES = 30L
private const val THUMB_PX = 400
private const val PREVIEW_PX = 2048
private const val POSTER_PX = 1280
private const val VIDEO_PX = 720

/** Where the tools are and how long they may run. Defaults use the PATH. */
data class MediaTools(
    val vipsthumbnail: String = "vipsthumbnail",
    val vipsheader: String = "vipsheader",
    val ffmpeg: String = "ffmpeg",
    val ffprobe: String = "ffprobe",
    val imageTimeout: Duration = Duration.ofMinutes(IMAGE_MINUTES),
    val videoTimeout: Duration = Duration.ofMinutes(VIDEO_MINUTES),
    val thumbSize: Int = THUMB_PX,
    val previewSize: Int = PREVIEW_PX,
    val posterWidth: Int = POSTER_PX,
    val videoHeight: Int = VIDEO_PX,
)

class MediaException(
    message: String,
) : RuntimeException(message)

/**
 * libvips (via `vipsthumbnail`) for photos and ffmpeg for clips, run as separate processes with one thread each to
 * stay inside the memory budget. The original file is only read. ICC profiles are kept by vips.
 */
class CliMediaProcessor(
    private val storage: LocalStorage,
    private val tools: MediaTools = MediaTools(),
) : MediaProcessor {
    override fun process(asset: Asset): MediaResult {
        val key = asset.originalKey ?: throw MediaException("asset has no original")
        val source = storage.path(key)
        val work = storage.newWorkDir()
        try {
            return if (asset.kind == AssetKind.VIDEO) video(asset, source, work) else photo(asset, source, work)
        } finally {
            work.toFile().deleteRecursively()
        }
    }

    private fun photo(
        asset: Asset,
        source: Path,
        work: Path,
    ): MediaResult {
        val (w, h) = orientedSize(source)
        val thumb = work.resolve("thumb.jpg")
        val preview = work.resolve("preview.jpg")
        vipsThumbnail(source, thumb, tools.thumbSize, QUALITY_THUMB)
        vipsThumbnail(source, preview, tools.previewSize, QUALITY_PREVIEW)
        val profile = IccReader.descriptionFromJpeg(Files.readAllBytes(preview))
        val renditions =
            listOf(
                store(asset, RenditionKind.THUMB, thumb, "thumb.jpg", profile),
                store(asset, RenditionKind.PREVIEW, preview, "preview.jpg", profile),
            )
        return MediaResult(w, h, null, profile, renditions)
    }

    private fun video(
        asset: Asset,
        source: Path,
        work: Path,
    ): MediaResult {
        val probe = probe(source)
        val poster = work.resolve("poster.jpg")
        val at = if (probe.durationMs > TWO_SECONDS) "1" else "0"
        run(
            listOf(
                tools.ffmpeg,
                "-nostdin",
                "-v",
                "error",
                "-y",
                "-ss",
                at,
                "-i",
                source.toString(),
                "-frames:v",
                "1",
                "-vf",
                "scale='min(${tools.posterWidth},iw)':-2",
                "-q:v",
                "3",
                poster.toString(),
            ),
            tools.videoTimeout,
        )
        if (!Files.exists(poster)) throw MediaException("no frame could be read")
        val thumb = work.resolve("thumb.jpg")
        vipsThumbnail(poster, thumb, tools.thumbSize, QUALITY_THUMB)
        val mp4 = work.resolve("video-720p.mp4")
        run(
            listOf(
                tools.ffmpeg,
                "-nostdin",
                "-v",
                "error",
                "-y",
                "-i",
                source.toString(),
                "-vf",
                "scale=-2:'min(${tools.videoHeight},ih)'",
                "-c:v",
                "libx264",
                "-preset",
                "veryfast",
                "-crf",
                "24",
                "-pix_fmt",
                "yuv420p",
                "-c:a",
                "aac",
                "-b:a",
                "128k",
                "-movflags",
                "+faststart",
                "-threads",
                "2",
                mp4.toString(),
            ),
            tools.videoTimeout,
        )
        val (pw, ph) = headerSize(poster)
        val (vw, vh) = probeOutput(mp4)
        val renditions =
            listOf(
                store(asset, RenditionKind.POSTER, poster, "poster.jpg", null, pw, ph),
                store(asset, RenditionKind.THUMB, thumb, "thumb.jpg", null),
                store(asset, RenditionKind.VIDEO_720P, mp4, "video-720p.mp4", null, vw, vh, "video/mp4"),
            )
        return MediaResult(probe.width, probe.height, probe.durationMs, null, renditions)
    }

    private fun vipsThumbnail(
        source: Path,
        dest: Path,
        size: Int,
        quality: Int,
    ) {
        run(
            listOf(
                tools.vipsthumbnail,
                source.toString(),
                "-s",
                "${size}x$size>",
                "-o",
                "$dest[Q=$quality,optimize_coding]",
            ),
            tools.imageTimeout,
        )
        if (!Files.exists(dest)) throw MediaException("vipsthumbnail wrote nothing")
    }

    /** The last line of `vipsheader -f field`. Library warnings on other lines are ignored. */
    private fun header(
        file: Path,
        field: String,
    ): String? =
        runCatching { run(listOf(tools.vipsheader, "-f", field, file.toString()), tools.imageTimeout) }
            .getOrNull()
            ?.lineSequence()
            ?.map { it.trim() }
            ?.lastOrNull { it.isNotEmpty() }

    private fun headerSize(file: Path): Pair<Int, Int> {
        val w = header(file, "width")?.toIntOrNull()
        val h = header(file, "height")?.toIntOrNull()
        if (w == null || h == null) throw MediaException("not a readable image")
        return w to h
    }

    /** Width and height as the picture is shown, after the EXIF orientation (5 to 8 mean a quarter turn). */
    private fun orientedSize(source: Path): Pair<Int, Int> {
        val (w, h) = headerSize(source)
        val turned = (header(source, "orientation")?.toIntOrNull() ?: 1) in QUARTER_TURNS
        return if (turned) h to w else w to h
    }

    private fun store(
        asset: Asset,
        kind: RenditionKind,
        file: Path,
        name: String,
        profile: String?,
        width: Int? = null,
        height: Int? = null,
        mime: String = "image/jpeg",
    ): Rendition {
        val (w, h) = if (width != null && height != null) width to height else headerSize(file)
        val key = "renditions/${asset.shootId.value}/${asset.id.value}/${asset.currentRevision}/$name"
        val blob = Files.newInputStream(file).use { storage.write(key, it, Long.MAX_VALUE) }
        return Rendition(asset.id, asset.currentRevision, kind, key, w, h, mime, blob.size, profile)
    }

    private data class Probe(
        val width: Int,
        val height: Int,
        val durationMs: Long,
    )

    private fun probe(file: Path): Probe {
        val out =
            run(
                listOf(
                    tools.ffprobe,
                    "-v",
                    "error",
                    "-select_streams",
                    "v:0",
                    "-show_entries",
                    "stream=width,height:format=duration",
                    "-of",
                    "json",
                    file.toString(),
                ),
                tools.imageTimeout,
            )
        val json = Json.parseToJsonElement(out).jsonObject
        val stream = json["streams"]?.jsonArray?.firstOrNull()?.jsonObject ?: throw MediaException("no video stream")
        val duration =
            json["format"]
                ?.jsonObject
                ?.get("duration")
                ?.jsonPrimitive
                ?.contentOrNull
                ?.toDoubleOrNull() ?: 0.0
        return Probe(stream.int("width"), stream.int("height"), (duration * MS).toLong())
    }

    private fun probeOutput(file: Path): Pair<Int, Int> = probe(file).let { it.width to it.height }

    private fun JsonObject.int(name: String): Int =
        this[name]?.jsonPrimitive?.intOrNull ?: this[name]?.jsonPrimitive?.doubleOrNull?.toInt()
            ?: throw MediaException("missing $name")

    /** Runs a tool without a shell. Output is capped, and the process is killed when it takes too long. */
    private fun run(
        command: List<String>,
        timeout: Duration,
    ): String {
        val builder = ProcessBuilder(command).redirectErrorStream(true)
        builder.environment()["VIPS_CONCURRENCY"] = "1"
        builder.environment()["VIPS_WARNING"] = "0"
        val process = builder.start()
        val output = StringBuilder()
        val reader =
            Thread {
                process.inputStream.bufferedReader().use { r ->
                    val buf = CharArray(BUFFER)
                    var n = r.read(buf)
                    while (n >= 0) {
                        if (output.length < MAX_OUTPUT) output.append(buf, 0, n)
                        n = r.read(buf)
                    }
                }
            }.apply { isDaemon = true }
        reader.start()
        if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
            process.destroyForcibly()
            throw MediaException("${command.first()} timed out")
        }
        reader.join(JOIN_MS)
        if (process.exitValue() != 0) {
            val text =
                output
                    .toString()
                    .lineSequence()
                    .filterNot { "openslide" in it }
                    .joinToString(
                        " ",
                    ).trim()
                    .take(ERROR_CHARS)
            throw MediaException("${command.first()} failed: $text")
        }
        return output.toString()
    }

    private companion object {
        const val QUALITY_THUMB = 80
        const val QUALITY_PREVIEW = 88
        const val TWO_SECONDS = 2000L
        const val MS = 1000
        const val BUFFER = 4096
        const val MAX_OUTPUT = 64 * 1024
        const val ERROR_CHARS = 300
        const val JOIN_MS = 1000L
        val QUARTER_TURNS = 5..8
    }
}
