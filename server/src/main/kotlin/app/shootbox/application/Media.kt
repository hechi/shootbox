// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.Asset
import app.shootbox.domain.AssetId
import app.shootbox.domain.AssetState
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit

enum class RenditionKind(
    val wire: String,
) {
    THUMB("thumb"),
    PREVIEW("preview"),
    POSTER("poster"),
    VIDEO_720P("video-720p"),
    WATERMARKED_PREVIEW("watermarked-preview"),
    ;

    companion object {
        fun fromWire(raw: String): RenditionKind? = entries.firstOrNull { it.wire == raw }
    }
}

data class Rendition(
    val assetId: AssetId,
    val revision: Int,
    val kind: RenditionKind,
    val key: String,
    val width: Int,
    val height: Int,
    val mimeType: String,
    val size: Long,
    val colorProfile: String?,
)

data class MediaResult(
    val width: Int?,
    val height: Int?,
    val durationMs: Long?,
    val colorProfile: String?,
    val renditions: List<Rendition>,
)

/** Port: turns an uploaded original into renditions. Never modifies the original. */
interface MediaProcessor {
    fun process(asset: Asset): MediaResult
}

interface RenditionRepository {
    fun replace(
        assetId: AssetId,
        revision: Int,
        renditions: List<Rendition>,
        at: Instant,
    )

    fun list(
        assetId: AssetId,
        revision: Int,
    ): List<Rendition>

    fun find(
        assetId: AssetId,
        revision: Int,
        kind: RenditionKind,
    ): Rendition?
}

data class Job(
    val id: String,
    val assetId: AssetId,
    val attempts: Int,
)

/** Port: a small durable work queue. One instance claims jobs one at a time. */
interface JobQueue {
    fun enqueue(
        assetId: AssetId,
        at: Instant,
    )

    fun claimNext(now: Instant): Job?

    fun complete(
        id: String,
        at: Instant,
    )

    fun retry(
        id: String,
        error: String,
        runAfter: Instant,
        at: Instant,
    )

    fun fail(
        id: String,
        error: String,
        at: Instant,
    )

    /** Puts jobs that were running when the process stopped back in the queue. */
    fun recoverRunning(at: Instant): Int
}

/** Port: signs and verifies short-lived URLs. */
interface UrlSigner {
    fun sign(payload: String): String

    fun verify(
        payload: String,
        signature: String,
    ): Boolean
}

class MediaProcessing(
    private val queue: JobQueue,
    private val assets: AssetRepository,
    private val shoots: ShootRepository,
    private val renditions: RenditionRepository,
    private val processor: MediaProcessor,
    private val audit: AuditLog,
    private val ids: IdGenerator,
    private val clock: Clock,
    private val maxAttempts: Int = DEFAULT_ATTEMPTS,
    private val backoff: Duration = Duration.ofMinutes(1),
) {
    private fun now() = clock.instant().truncatedTo(ChronoUnit.MILLIS)

    fun enqueue(asset: Asset) = queue.enqueue(asset.id, now())

    fun recover(): Int = queue.recoverRunning(now())

    /** Runs one queued job. Returns false when there was nothing to do. */
    fun runNext(): Boolean {
        val job = queue.claimNext(now()) ?: return false
        val asset = assets.findById(job.assetId)
        if (asset == null || asset.state == AssetState.READY) {
            queue.complete(job.id, now())
            return true
        }
        try {
            val result = processor.process(asset)
            renditions.replace(asset.id, asset.currentRevision, result.renditions, now())
            assets.update(
                asset.copy(
                    state = AssetState.READY,
                    width = result.width ?: asset.width,
                    height = result.height ?: asset.height,
                    durationMs = result.durationMs,
                    colorProfile = result.colorProfile,
                ),
            )
            queue.complete(job.id, now())
            audit(asset, "asset.processed")
        } catch (e: Exception) {
            handleFailure(job, asset, e)
        }
        return true
    }

    private fun handleFailure(
        job: Job,
        asset: Asset,
        e: Exception,
    ) {
        val message = (e.message ?: e.javaClass.simpleName).take(MAX_ERROR)
        if (job.attempts + 1 >= maxAttempts) {
            queue.fail(job.id, message, now())
            assets.update(asset.copy(state = AssetState.FAILED))
            audit(asset, "asset.processing_failed")
        } else {
            queue.retry(job.id, message, now().plus(backoff.multipliedBy((job.attempts + 1).toLong())), now())
        }
    }

    private fun audit(
        asset: Asset,
        action: String,
    ) {
        val org = shoots.orgOf(asset.shootId) ?: return
        audit.record(
            AuditEntry(ids.newId(), org, asset.shootId, "system", action, mapOf("filename" to asset.filename), now()),
        )
    }

    companion object {
        const val DEFAULT_ATTEMPTS = 3
        private const val MAX_ERROR = 500
    }
}

/** A link the HTTP adapter turns into a full URL. */
data class SignedRef(
    val assetId: AssetId,
    val kind: String,
    val revision: Int,
    val expires: Instant,
    val signature: String,
) {
    fun path(prefix: String = "/v1/media") =
        "$prefix/${assetId.value}/$kind?rev=$revision&exp=${expires.epochSecond}&sig=$signature"
}

data class RenditionLink(
    val rendition: Rendition,
    val ref: SignedRef,
)

/** What the media route streams. */
data class MediaFile(
    val key: String,
    val mimeType: String,
    val size: Long,
    val downloadName: String?,
)

class MediaAccess(
    private val assets: AssetRepository,
    private val shoots: ShootRepository,
    private val renditions: RenditionRepository,
    private val storage: ObjectStorage,
    private val signer: UrlSigner,
    private val audit: AuditLog,
    private val ids: IdGenerator,
    private val clock: Clock,
    private val linkLifetime: Duration = Duration.ofMinutes(LINK_MINUTES),
) {
    private val gate = AccessGate(assets, shoots)

    private fun now() = clock.instant().truncatedTo(ChronoUnit.MILLIS)

    private fun payload(
        assetId: AssetId,
        kind: String,
        revision: Int,
        expires: Instant,
    ) = "${assetId.value}|$kind|$revision|${expires.epochSecond}"

    private fun ref(
        assetId: AssetId,
        kind: String,
        revision: Int,
    ): SignedRef {
        val exp = now().plus(linkLifetime).truncatedTo(ChronoUnit.SECONDS)
        return SignedRef(assetId, kind, revision, exp, signer.sign(payload(assetId, kind, revision, exp)))
    }

    fun list(
        p: Principal,
        id: AssetId,
    ): List<RenditionLink> = list(Actor.Staff(p), id)

    fun list(
        actor: Actor,
        id: AssetId,
    ): List<RenditionLink> {
        val (a, _) = gate.asset(actor, id)
        return renditions
            .list(a.id, a.currentRevision)
            .map { RenditionLink(it, ref(a.id, it.kind.wire, a.currentRevision)) }
    }

    fun download(
        p: Principal,
        id: AssetId,
        revision: Int?,
    ): SignedRef = download(Actor.Staff(p), id, revision)

    /** A signed link to the original. Writing the audit entry here records who asked for the file. */
    fun download(
        actor: Actor,
        id: AssetId,
        revision: Int?,
    ): SignedRef {
        val (a, access) = gate.asset(actor, id)
        if (access.guest != null && !access.guest.tools.downloads) forbidden("share.downloads_disabled")
        if (revision != null && revision != a.currentRevision) notFound("revision.not_found")
        if (a.originalKey == null || a.state == AssetState.UPLOADING) notFound("asset.not_ready")
        audit.record(
            AuditEntry(
                ids.newId(),
                access.orgId,
                a.shootId,
                access.name,
                "asset.downloaded",
                mapOf("filename" to a.filename),
                now(),
            ),
        )
        return ref(a.id, ORIGINAL, a.currentRevision)
    }

    /** Checks the signature and expiry, then returns what to stream. No sign-in needed: the signature is the grant. */
    fun resolve(
        assetId: AssetId,
        kind: String,
        revision: Int,
        expiresEpoch: Long,
        signature: String,
    ): MediaFile {
        val expires = Instant.ofEpochSecond(expiresEpoch)
        if (!signer.verify(payload(assetId, kind, revision, expires), signature)) forbidden("media.bad_signature")
        if (!expires.isAfter(clock.instant())) forbidden("media.link_expired")
        val asset = assets.findById(assetId) ?: notFound("asset.not_found")
        if (revision != asset.currentRevision) notFound("revision.not_found")
        if (kind == ORIGINAL) {
            val key = asset.originalKey ?: notFound("asset.not_ready")
            return MediaFile(key, asset.mimeType ?: "application/octet-stream", storage.size(key), asset.filename)
        }
        val wire = RenditionKind.fromWire(kind) ?: notFound("rendition.not_found")
        val r = renditions.find(assetId, revision, wire) ?: notFound("rendition.not_found")
        return MediaFile(r.key, r.mimeType, storage.size(r.key), null)
    }

    companion object {
        const val ORIGINAL = "original"
        private const val LINK_MINUTES = 10L
    }
}
