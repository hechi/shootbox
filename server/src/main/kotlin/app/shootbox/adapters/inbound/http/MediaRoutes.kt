// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import app.shootbox.application.AppException
import app.shootbox.application.FailureKind
import app.shootbox.application.MediaAccess
import app.shootbox.application.MediaFile
import app.shootbox.application.ObjectStorage
import app.shootbox.application.SignedRef
import app.shootbox.domain.AssetId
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
import io.ktor.server.response.respondRedirect
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.jvm.javaio.toByteReadChannel
import kotlinx.serialization.Serializable
import java.io.InputStream
import java.util.UUID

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
        val ref =
            media.link(
                actor,
                assetIdOr404(call.parameters["assetId"]),
                call.parameters["kind"].orEmpty(),
                revisionParam(call),
            )
        // The link lives for ten minutes. The redirect may be kept for half of that.
        call.response.header(HttpHeaders.CacheControl, "private, max-age=$REDIRECT_SECONDS")
        call.respondRedirect(ref.url(call.baseUrl(settings)))
    }
    get("/assets/{assetId}/download") {
        val p = authn.actor(call)
        val revision = revisionParam(call)
        val ref = media.download(p, assetIdOr404(call.parameters["assetId"]), revision)
        call.response.header(HttpHeaders.CacheControl, "no-store")
        call.respondRedirect(ref.url(call.baseUrl(settings)))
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
