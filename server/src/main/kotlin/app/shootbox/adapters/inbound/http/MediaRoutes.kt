// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import app.shootbox.application.AppException
import app.shootbox.application.ArchiveEntry
import app.shootbox.application.FailureKind
import app.shootbox.application.MediaAccess
import app.shootbox.application.MediaFile
import app.shootbox.application.ObjectStorage
import app.shootbox.application.ShootArchive
import app.shootbox.application.SignedRef
import app.shootbox.domain.AssetId
import app.shootbox.domain.FieldError
import app.shootbox.domain.ShootId
import app.shootbox.domain.ValidationException
import io.ktor.http.ContentDisposition
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.server.application.ApplicationCall
import io.ktor.server.plugins.origin
import io.ktor.server.request.header
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondOutputStream
import io.ktor.server.response.respondRedirect
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.jvm.javaio.toByteReadChannel
import kotlinx.serialization.Serializable
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.Semaphore
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@Serializable
data class RenditionDto(
    val kind: String,
    val url: String,
    val width: Int,
    val height: Int,
    val mimeType: String,
    val colorProfile: String? = null,
)

@Serializable
data class RenditionListDto(
    val items: List<RenditionDto>,
)

private fun assetIdOr404(raw: String?) =
    runCatching { UUID.fromString(raw) }.getOrNull()?.let { AssetId(it.toString()) }
        ?: throw AppException(FailureKind.NOT_FOUND, "asset.not_found")

/** The public address clients should use. Behind a proxy, set SHOOTBOX_PUBLIC_URL. */
fun ApplicationCall.baseUrl(settings: HttpSettings): String {
    settings.publicUrl?.let { return it.trimEnd('/') }
    val host = request.header(HttpHeaders.Host) ?: request.origin.serverHost
    return "${request.origin.scheme}://$host"
}

private fun SignedRef.url(base: String) = base + path()

/** `?revision=` as a number from 1. Anything else names no revision. */
private fun revisionParam(call: ApplicationCall): Int? =
    call.request.queryParameters["revision"]?.let { it.toIntOrNull()?.takeIf { n -> n >= 1 } ?: noRevision() }

private const val REDIRECT_SECONDS = 300

private fun badSignature(): Nothing = throw AppException(FailureKind.FORBIDDEN, "media.bad_signature")

private fun noRevision(): Nothing = throw AppException(FailureKind.NOT_FOUND, "revision.not_found")

fun Route.mediaRoutes(
    authn: Authn,
    media: MediaAccess,
    storage: ObjectStorage,
    settings: HttpSettings,
) {
    get("/assets/{assetId}/renditions") {
        val p = authn.actor(call)
        val base = call.baseUrl(settings)
        val items =
            media.list(p, assetIdOr404(call.parameters["assetId"]), revisionParam(call)).map {
                RenditionDto(
                    it.rendition.kind.wire,
                    it.ref.url(base),
                    it.rendition.width,
                    it.rendition.height,
                    it.rendition.mimeType,
                    it.rendition.colorProfile,
                )
            }
        call.response.header(HttpHeaders.CacheControl, "no-store")
        call.respond(RenditionListDto(items))
    }
    get("/assets/{assetId}/renditions/{kind}") {
        val actor = authn.actor(call)
        val revision = revisionParam(call)
        val ref =
            media.link(
                actor,
                assetIdOr404(call.parameters["assetId"]),
                call.parameters["kind"].orEmpty(),
                revision,
            )
        // The link lives for ten minutes. A named revision never changes, so its redirect may be kept for half of
        // that. Without one the answer is the current version: a new upload must show at once, so the browser asks
        // again each time (and keeps the picture behind the signed link).
        call.response.header(
            HttpHeaders.CacheControl,
            if (revision == null) "private, no-cache" else "private, max-age=$REDIRECT_SECONDS",
        )
        call.respondRedirect(ref.url(call.baseUrl(settings)))
    }
    get("/assets/{assetId}/download") {
        val p = authn.actor(call)
        val revision = revisionParam(call)
        val ref = media.download(p, assetIdOr404(call.parameters["assetId"]), revision)
        call.response.header(HttpHeaders.CacheControl, "no-store")
        call.respondRedirect(ref.url(call.baseUrl(settings)))
    }
    get("/shoots/{shootId}/download") {
        val actor = authn.actor(call)
        val shootId =
            runCatching { UUID.fromString(call.parameters["shootId"]) }.getOrNull()?.let { ShootId(it.toString()) }
                ?: throw AppException(FailureKind.NOT_FOUND, "shoot.not_found")
        val only = call.request.queryParameters["assets"]?.let(::archiveSelection)
        if (!archiveSlots.tryAcquire()) {
            call.response.header(HttpHeaders.RetryAfter, "30")
            throw AppException(FailureKind.TOO_MANY_REQUESTS, "download.busy")
        }
        try {
            val archive = media.archive(actor, shootId, only)
            call.response.header(HttpHeaders.CacheControl, "no-store")
            call.response.header(
                HttpHeaders.ContentDisposition,
                ContentDisposition.Attachment
                    .withParameter(ContentDisposition.Parameters.FileName, zipName(archive.shootName))
                    .toString(),
            )
            call.respondOutputStream(ContentType.Application.Zip) { writeZip(archive, storage) }
        } finally {
            archiveSlots.release()
        }
    }
    get("/media/{assetId}/{kind}") {
        val q = call.request.queryParameters
        val file =
            media.resolve(
                assetIdOr404(call.parameters["assetId"]),
                call.parameters["kind"].orEmpty(),
                q["rev"]?.toIntOrNull() ?: badSignature(),
                q["exp"]?.toLongOrNull() ?: badSignature(),
                q["sig"].orEmpty(),
            )
        call.respondFile(file, storage)
    }
}

/** The `assets` of a shoot ZIP: comma-separated file ids, at most [MAX_ARCHIVE_SELECTION]. */
internal fun archiveSelection(raw: String): Set<AssetId> {
    val parts = raw.split(',').map { it.trim() }
    val ids = parts.map { p -> runCatching { UUID.fromString(p) }.getOrNull()?.let { AssetId(it.toString()) } }
    if (parts.size > MAX_ARCHIVE_SELECTION || ids.any { it == null }) {
        throw ValidationException(listOf(FieldError("assets", "download.assets_invalid")))
    }
    return ids.filterNotNull().toSet()
}

internal const val MAX_ARCHIVE_SELECTION = 100

/** At most this many ZIP files are written at a time, to keep memory and disk reads small. */
internal val archiveSlots = Semaphore(2)

/** "Summer campaign.zip", with nothing in the name that a file system or a header could take badly. */
internal fun zipName(shootName: String): String {
    val base =
        shootName
            .map { if (it.isLetterOrDigit() || it in " ._-()") it else '_' }
            .joinToString("")
            .trim()
            .take(100)
            .ifEmpty { "shoot" }
    return "$base.zip"
}

/** Files are already compressed, so they are stored as they are. A file that cannot be read is left out. */
private fun OutputStream.writeZip(
    archive: ShootArchive,
    storage: ObjectStorage,
) = writeZip(archive.entries, storage)

internal fun OutputStream.writeZip(
    entries: List<ArchiveEntry>,
    storage: ObjectStorage,
) {
    ZipOutputStream(this).use { zip ->
        zip.setLevel(Deflater.NO_COMPRESSION)
        for (e in entries) {
            val input = runCatching { storage.open(e.key) }.getOrNull() ?: continue
            input.use {
                zip.putNextEntry(ZipEntry(e.name))
                it.copyTo(zip)
                zip.closeEntry()
            }
        }
    }
}

internal class Range(
    val start: Long,
    val end: Long,
)

/** Single byte ranges only: `bytes=a-b`, `bytes=a-`, `bytes=-n`. Returns null when the header is not usable. */
internal fun parseRange(
    header: String,
    size: Long,
): Range? {
    if (!header.startsWith("bytes=") || ',' in header) return null
    val (from, to) = header.removePrefix("bytes=").split('-', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
    val range =
        when {
            from.isEmpty() -> to.toLongOrNull()?.takeIf { it > 0 }?.let { Range(maxOf(0, size - it), size - 1) }
            else ->
                from.toLongOrNull()?.let { s ->
                    Range(
                        s,
                        to.toLongOrNull()?.let { minOf(it, size - 1) } ?: (size - 1),
                    )
                }
        }
    return range?.takeIf { it.start in 0..it.end && it.start < size }
}

private suspend fun ApplicationCall.respondFile(
    file: MediaFile,
    storage: ObjectStorage,
) {
    val type = ContentType.parse(file.mimeType)
    response.header(HttpHeaders.AcceptRanges, "bytes")
    response.header(HttpHeaders.CacheControl, "private, max-age=300")
    file.downloadName?.let {
        response.header(
            HttpHeaders.ContentDisposition,
            ContentDisposition.Attachment
                .withParameter(
                    io.ktor.http.ContentDisposition.Parameters.FileName,
                    it,
                ).toString(),
        )
    }
    // Only a single `bytes=` range is supported. Anything else is ignored and the whole file is sent.
    val header = request.header(HttpHeaders.Range)?.takeIf { it.startsWith("bytes=") && ',' !in it }
    val range = header?.let { parseRange(it, file.size) }
    if (header != null && range == null) {
        response.header(HttpHeaders.ContentRange, "bytes */${file.size}")
        respondProblem(HttpStatusCode.RequestedRangeNotSatisfiable, "Range not satisfiable", "media.range_invalid")
        return
    }
    val start = range?.start ?: 0
    val length = if (range != null) range.end - range.start + 1 else file.size
    if (range != null) response.header(HttpHeaders.ContentRange, "bytes ${range.start}-${range.end}/${file.size}")
    val input = storage.open(file.key, start)
    respond(
        object : OutgoingContent.ReadChannelContent() {
            override val contentLength = length
            override val contentType = type
            override val status = if (range != null) HttpStatusCode.PartialContent else HttpStatusCode.OK

            override fun readFrom(): ByteReadChannel = LimitedInputStream(input, length).toByteReadChannel()
        },
    )
}

private class LimitedInputStream(
    private val delegate: InputStream,
    private var left: Long,
) : InputStream() {
    override fun read(): Int {
        if (left <= 0) return -1
        return delegate.read().also { if (it >= 0) left-- }
    }

    override fun read(
        b: ByteArray,
        off: Int,
        len: Int,
    ): Int {
        if (left <= 0) return -1
        val n = delegate.read(b, off, minOf(len.toLong(), left).toInt())
        if (n > 0) left -= n
        return n
    }

    override fun close() = delegate.close()
}
