// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.media

import java.io.ByteArrayOutputStream

/** Reads the description of an embedded ICC profile, for example `sRGB IEC61966-2.1`. Only JPEG is supported. */
object IccReader {
    private val signature = "ICC_PROFILE\u0000".toByteArray(Charsets.ISO_8859_1)

    // JPEG: every segment starts with 0xFF and a marker byte. APP2 (0xE2) carries ICC data in numbered chunks.
    private const val BYTE = 0xFF
    private const val SOI = 0xD8
    private const val APP2 = 0xE2
    private const val SOS = 0xDA
    private const val EOI = 0xD9
    private const val SEGMENT_HEADER = 4
    private const val SEGMENT_LENGTH_AT = 2
    private const val MIN_SEGMENT = 2
    private const val SEQ_BYTES = 2

    // ICC: a 128 byte header, a tag count, then 12 byte tag entries (signature, offset, size).
    private const val ICC_HEADER = 128
    private const val TAG_COUNT_BYTES = 4
    private const val TAG_ENTRY = 12
    private const val TAG_OFFSET_AT = 4
    private const val TAG_SIZE_AT = 8
    private const val MAX_TAGS = 200
    private const val MAX_RECORDS = 50
    private const val DESC_LENGTH_AT = 8
    private const val DESC_TEXT_AT = 12
    private const val MLUC_COUNT_AT = 8
    private const val MLUC_SIZE_AT = 12
    private const val MLUC_FIRST_AT = 16
    private const val MLUC_RECORD_MIN = 12
    private const val MLUC_LENGTH_AT = 4
    private const val MLUC_OFFSET_AT = 8
    private const val LANG_BYTES = 2
    private const val TYPE_BYTES = 4

    fun descriptionFromJpeg(jpeg: ByteArray): String? = profileFromJpeg(jpeg)?.let(::description)

    /** Joins the APP2 ICC chunks of a JPEG, in order. */
    fun profileFromJpeg(jpeg: ByteArray): ByteArray? {
        if (jpeg.size < SEGMENT_HEADER || jpeg.u8(0) != BYTE || jpeg.u8(1) != SOI) return null
        val chunks = sortedMapOf<Int, ByteArray>()
        var at = SEGMENT_LENGTH_AT
        while (at + SEGMENT_HEADER <= jpeg.size && jpeg.u8(at) == BYTE && jpeg.u8(at + 1) !in setOf(SOS, EOI)) {
            val length = jpeg.u16(at + SEGMENT_LENGTH_AT)
            val end = at + SEGMENT_LENGTH_AT + length
            if (length < MIN_SEGMENT || end > jpeg.size) break
            if (jpeg.u8(at + 1) ==
                APP2
            ) {
                readChunk(jpeg, at + SEGMENT_HEADER, end)?.let { (seq, data) -> chunks[seq] = data }
            }
            at = end
        }
        if (chunks.isEmpty()) return null
        return ByteArrayOutputStream().also { out -> chunks.values.forEach(out::write) }.toByteArray()
    }

    private fun readChunk(
        jpeg: ByteArray,
        start: Int,
        end: Int,
    ): Pair<Int, ByteArray>? {
        if (end - start <= signature.size + SEQ_BYTES || !jpeg.startsWithAt(start, signature)) return null
        val seq = jpeg.u8(start + signature.size)
        return seq to jpeg.copyOfRange(start + signature.size + SEQ_BYTES, end)
    }

    /** The `desc` tag: ICC v2 `desc` text or v4 `mluc` text, English if there is one. */
    fun description(profile: ByteArray): String? {
        if (profile.size < ICC_HEADER + TAG_COUNT_BYTES) return null
        val count = profile.u32(ICC_HEADER)
        val entries = (0 until minOf(count, MAX_TAGS)).map { ICC_HEADER + TAG_COUNT_BYTES + it * TAG_ENTRY }
        val entry =
            entries.firstOrNull { it + TAG_ENTRY <= profile.size && profile.ascii(it, TYPE_BYTES) == "desc" }
                ?: return null
        val offset = profile.u32(entry + TAG_OFFSET_AT)
        val size = profile.u32(entry + TAG_SIZE_AT)
        return if (offset < 0 || size < 0 || offset + size > profile.size) null else textTag(profile, offset)
    }

    private fun textTag(
        p: ByteArray,
        offset: Int,
    ): String? =
        when (p.ascii(offset, TYPE_BYTES)) {
            "desc" -> {
                val length = p.u32(offset + DESC_LENGTH_AT)
                if (length < 1 ||
                    offset + DESC_TEXT_AT + length > p.size
                ) {
                    null
                } else {
                    p.ascii(offset + DESC_TEXT_AT, length - 1).trim()
                }
            }
            "mluc" -> mluc(p, offset)
            else -> null
        }

    private fun mluc(
        p: ByteArray,
        offset: Int,
    ): String? {
        val records = p.u32(offset + MLUC_COUNT_AT)
        val recordSize = p.u32(offset + MLUC_SIZE_AT)
        val texts =
            (0 until minOf(records, MAX_RECORDS)).mapNotNull { r ->
                val at = offset + MLUC_FIRST_AT + r * recordSize
                if (at + MLUC_RECORD_MIN > p.size) return@mapNotNull null
                val length = p.u32(at + MLUC_LENGTH_AT)
                val start = offset + p.u32(at + MLUC_OFFSET_AT)
                if (length < 0 ||
                    start < 0 ||
                    start + length > p.size
                ) {
                    null
                } else {
                    p.ascii(at, LANG_BYTES) to
                        String(p, start, length, Charsets.UTF_16BE).trim()
                }
            }
        return (texts.firstOrNull { it.first == "en" } ?: texts.firstOrNull())?.second
    }

    private fun ByteArray.u8(at: Int) = this[at].toInt() and BYTE

    private fun ByteArray.u16(at: Int) = (u8(at) shl Byte.SIZE_BITS) or u8(at + 1)

    private fun ByteArray.u32(at: Int): Int =
        if (at < 0 || at + Int.SIZE_BYTES > size) -1 else (u16(at) shl Short.SIZE_BITS) or u16(at + 2)

    private fun ByteArray.ascii(
        at: Int,
        length: Int,
    ) = String(this, at, length, Charsets.ISO_8859_1)

    private fun ByteArray.startsWithAt(
        at: Int,
        prefix: ByteArray,
    ) = at + prefix.size <= size && prefix.indices.all { this[at + it] == prefix[it] }
}
