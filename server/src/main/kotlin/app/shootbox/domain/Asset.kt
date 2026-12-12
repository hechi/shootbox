// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.domain

import java.time.Instant

@JvmInline
value class AssetId(
    val value: String,
)

enum class AssetKind { PHOTO, VIDEO }

enum class AssetState { UPLOADING, PROCESSING, READY, FAILED }

data class Asset(
    val id: AssetId,
    val shootId: ShootId,
    val kind: AssetKind,
    val filename: String,
    val state: AssetState,
    val mimeType: String? = null,
    val size: Long? = null,
    val width: Int? = null,
    val height: Int? = null,
    val durationMs: Long? = null,
    val colorProfile: String? = null,
    val capturedAt: Instant? = null,
    val currentRevision: Int = 1,
    val originalKey: String? = null,
    val sha256: String? = null,
    val createdBy: String? = null,
    val createdAt: Instant,
    /** Clients see the earlier versions too. Off: only the newest version shown to them. */
    val earlierVersionsVisible: Boolean = true,
)

/** What a file really is, decided from its bytes. */
data class FileType(
    val kind: AssetKind,
    val mime: String,
    val raw: Boolean = false,
)

/**
 * Decides the type of a file from its first bytes, never from its name or the declared type.
 * Unknown content returns null and is refused.
 */
object ContentSniffer {
    const val HEADER_BYTES = 64

    private fun magic(vararg bytes: Int) = ByteArray(bytes.size) { bytes[it].toByte() }

    private val jpeg = magic(0xFF, 0xD8, 0xFF)
    private val png = magic(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private val tiffLittle = magic(0x49, 0x49, 0x2A, 0x00)
    private val tiffBig = magic(0x4D, 0x4D, 0x00, 0x2A)

    // Olympus (ORF) and Panasonic (RW2) use their own TIFF-like magic.
    private val olympus = magic(0x49, 0x49, 0x52, 0x4F)
    private val panasonic = magic(0x49, 0x49, 0x55, 0x00)

    private const val FTYP_OFFSET = 4
    private const val BRAND_OFFSET = 8
    private const val BRAND_LENGTH = 4

    private val rawExtensions = setOf("cr2", "cr3", "nef", "nrw", "arw", "dng", "raf", "orf", "rw2", "pef", "srw")

    fun sniff(
        header: ByteArray,
        filename: String,
    ): FileType? {
        val rawByName = filename.substringAfterLast('.', "").lowercase() in rawExtensions
        return when {
            header.startsWith(jpeg) -> FileType(AssetKind.PHOTO, "image/jpeg")
            header.startsWith(png) -> FileType(AssetKind.PHOTO, "image/png")
            header.startsWith(tiffLittle) || header.startsWith(tiffBig) ->
                FileType(AssetKind.PHOTO, if (rawByName) "image/x-raw" else "image/tiff", raw = rawByName)
            header.startsWith(olympus) || header.startsWith(panasonic) ->
                if (rawByName) FileType(AssetKind.PHOTO, "image/x-raw", raw = true) else null
            header.asciiAt(0, "FUJIFILMCCD-RAW") -> FileType(AssetKind.PHOTO, "image/x-raw", raw = true)
            header.asciiAt(FTYP_OFFSET, "ftyp") -> sniffIsoBox(header, rawByName)
            else -> null
        }
    }

    private fun sniffIsoBox(
        header: ByteArray,
        rawByName: Boolean,
    ): FileType? {
        val brand =
            if (header.size >=
                BRAND_OFFSET + BRAND_LENGTH
            ) {
                String(header, BRAND_OFFSET, BRAND_LENGTH, Charsets.US_ASCII)
            } else {
                ""
            }
        return when {
            brand == "crx " -> FileType(AssetKind.PHOTO, "image/x-raw", raw = true)
            brand == "qt  " -> FileType(AssetKind.VIDEO, "video/quicktime")
            brand.startsWith("heic") || brand.startsWith("heix") || brand.startsWith("mif1") -> null
            rawByName -> null
            else -> FileType(AssetKind.VIDEO, "video/mp4")
        }
    }

    private fun ByteArray.startsWith(prefix: ByteArray): Boolean =
        size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }

    private fun ByteArray.asciiAt(
        offset: Int,
        text: String,
    ): Boolean = size >= offset + text.length && String(this, offset, text.length, Charsets.US_ASCII) == text
}

object Filenames {
    const val MAX_LENGTH = 255

    /** Strips any directory part and control characters. Returns null if nothing usable is left. */
    fun clean(raw: String): String? {
        val base = raw.replace('\\', '/').substringAfterLast('/')
        val cleaned = base.filter { it.code >= SPACE && it.code != DELETE }.trim().trimStart('.')
        if (cleaned.isEmpty() || cleaned.length > MAX_LENGTH) return null
        return cleaned
    }

    private const val SPACE = 0x20
    private const val DELETE = 0x7F
}
