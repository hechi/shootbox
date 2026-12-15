// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.Asset
import app.shootbox.domain.AssetId
import app.shootbox.domain.AssetState
import app.shootbox.domain.Filenames
import app.shootbox.domain.Revision
import app.shootbox.domain.RevisionState
import app.shootbox.domain.ShootId
import app.shootbox.domain.atRevision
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
    val revision: Int = 1,
)

/** Port: a small durable work queue. One instance claims jobs one at a time. */
interface JobQueue {
    fun enqueue(
        assetId: AssetId,
        at: Instant,
        revision: Int = 1,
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
    private val revisions: RevisionRepository,
    private val comments: CommentRepository,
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

    fun enqueue(
        asset: Asset,
        revision: Int = asset.currentRevision,
    ) = queue.enqueue(asset.id, now(), revision)

    fun recover(): Int = queue.recoverRunning(now())

    /** Runs one queued job. Returns false when there was nothing to do. */
    fun runNext(): Boolean {
        val job = queue.claimNext(now()) ?: return false
        val asset = assets.findById(job.assetId)
        val revision = asset?.let { revisions.find(it.id, job.revision) }
        if (asset == null || revision == null || revision.state == RevisionState.READY) {
            queue.complete(job.id, now())
            return true
        }
        try {
            finish(asset, revision, processor.process(asset.atRevision(revision)))
            queue.complete(job.id, now())
        } catch (e: Exception) {
            handleFailure(job, asset, revision, e)
        }
        return true
    }

    private fun finish(
        asset: Asset,
        revision: Revision,
        result: MediaResult,
    ) {
        renditions.replace(asset.id, revision.number, result.renditions, now())
        val ready =
            revision.copy(
                state = RevisionState.READY,
                width = result.width ?: revision.width,
                height = result.height ?: revision.height,
                durationMs = result.durationMs,
                colorProfile = result.colorProfile,
            )
        revisions.update(ready)
        // The asset shows its newest finished revision. A slow older one never replaces a newer one.
        if (ready.number >= asset.currentRevision) assets.update(asset.atRevision(ready).copy(state = AssetState.READY))
        if (ready.state == RevisionState.READY) shoots.setCoverIfMissing(asset.shootId, asset.id)
        val resolved = comments.resolveByRevision(ready.resolvesCommentIds, asset.id, ready.number)
        // A new version that clients may see is news to the clients who have the shoot open, from the moment it is
        // ready (the news of its start came before there was anything to see).
        val forClients = ready.number > 1 && ready.visibleToClient
        audit(
            asset,
            "asset.processed",
            mapOf("revision" to ready.number.toString(), "forClients" to forClients.toString()),
        )
        if (resolved >
            0
        ) {
            audit(
                asset,
                "revision.resolved_comments",
                mapOf(
                    "revision" to ready.number.toString(),
                    "count" to resolved.toString(),
                ),
            )
        }
    }

    private fun handleFailure(
        job: Job,
        asset: Asset,
        revision: Revision,
        e: Exception,
    ) {
        val message = (e.message ?: e.javaClass.simpleName).take(MAX_ERROR)
        if (job.attempts + 1 >= maxAttempts) {
            queue.fail(job.id, message, now())
            revisions.update(revision.copy(state = RevisionState.FAILED))
            if (revision.number == 1) assets.update(asset.copy(state = AssetState.FAILED))
            audit(asset, "asset.processing_failed", mapOf("revision" to revision.number.toString()))
        } else {
            queue.retry(job.id, message, now().plus(backoff.multipliedBy((job.attempts + 1).toLong())), now())
        }
    }

    private fun audit(
        asset: Asset,
        action: String,
        extra: Map<String, String> = emptyMap(),
    ) {
        val org = shoots.orgOf(asset.shootId) ?: return
        audit.record(
            AuditEntry(
                ids.newId(),
                org,
                asset.shootId,
                "system",
                action,
                mapOf("filename" to asset.filename) + extra,
                now(),
            ),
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

/** One file of a shoot ZIP: its name inside the ZIP and where it is stored. */
data class ArchiveEntry(
    val name: String,
    val key: String,
)

data class ShootArchive(
    val shootName: String,
    val entries: List<ArchiveEntry>,
)

/** A name that is free in a ZIP: no folders in it, and " (2)" before the extension when it is taken. */
internal fun uniqueName(
    filename: String,
    taken: MutableSet<String>,
): String {
    val clean =
        filename
            .replace('/', '_')
            .replace('\\', '_')
            .trim()
            .ifEmpty { "file" }
    val dot = clean.lastIndexOf('.').takeIf { it > 0 } ?: clean.length
    var candidate = clean
    var n = 2
    while (!taken.add(candidate.lowercase())) {
        candidate = "${clean.substring(0, dot)} ($n)${clean.substring(dot)}"
        n++
    }
    return candidate
}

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
    private val revisions: RevisionRepository,
    private val renditions: RenditionRepository,
    private val storage: ObjectStorage,
    private val signer: UrlSigner,
    private val audit: AuditLog,
    private val ids: IdGenerator,
    private val clock: Clock,
    private val linkLifetime: Duration = Duration.ofMinutes(LINK_MINUTES),
) {
    private val gate = AccessGate(assets, shoots)
    private val seen = RevisionAccess(revisions)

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
    ): List<RenditionLink> = list(Actor.Staff(p), id, null)

    /** Renditions of one revision, by default the one the actor sees now. */
    fun list(
        actor: Actor,
        id: AssetId,
        revision: Int?,
    ): List<RenditionLink> {
        val (a, access) = gate.asset(actor, id)
        val r =
            if (revision ==
                null
            ) {
                seen.current(a, access) ?: return emptyList()
            } else {
                seen.resolve(a, access, revision)
            }
        return renditions
            .list(a.id, r.number)
            .map { RenditionLink(it, ref(a.id, it.kind.wire, r.number)) }
    }

    /**
     * A signed link to one rendition. Pages use it for pictures: the address of the picture stays the same, and each
     * time it is opened it leads to a fresh link.
     */
    fun link(
        actor: Actor,
        id: AssetId,
        kind: String,
        revision: Int?,
    ): SignedRef {
        val wire = RenditionKind.fromWire(kind) ?: notFound("rendition.not_found")
        val (a, access) = gate.asset(actor, id)
        val r = seen.resolve(a, access, revision)
        renditions.find(a.id, r.number, wire) ?: notFound("rendition.not_found")
        return ref(a.id, wire.wire, r.number)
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
        val r = seen.resolve(a, access, revision)
        if (r.originalKey == null || r.state == RevisionState.UPLOADING) notFound("asset.not_ready")
        audit.record(
            access.entry(
                ids,
                a.shootId,
                a.id,
                "asset.downloaded",
                mapOf(
                    "filename" to Filenames.downloadName(a.filename, r.filename),
                    "revision" to r.number.toString(),
                ),
                now(),
            ),
        )
        return ref(a.id, ORIGINAL, r.number)
    }

    /**
     * The originals of a shoot for one ZIP, as the actor sees them now: finished files only, the newest version they
     * may see. Writing the audit entry here records who asked for the files.
     */
    fun archive(
        actor: Actor,
        shootId: ShootId,
        /** Only these files, for a selection; null is every file. */
        only: Set<AssetId>? = null,
    ): ShootArchive {
        val access = gate.shoot(actor, shootId)
        if (access.guest != null && !access.guest.tools.downloads) forbidden("share.downloads_disabled")
        val shoot = shoots.find(access.orgId, shootId) ?: notFound("shoot.not_found")
        val names = mutableSetOf<String>()
        val entries = mutableListOf<ArchiveEntry>()
        var after: AssetPageKey? = null
        do {
            val page = assets.list(shootId, AssetFilter(readyOnly = true), after, ARCHIVE_PAGE)
            for (a in page.items) {
                if (only != null && a.id !in only) continue
                val r = seen.current(a, access)
                val key = r?.originalKey
                if (r == null || key == null || r.state != RevisionState.READY) continue
                entries += ArchiveEntry(uniqueName(Filenames.downloadName(a.filename, r.filename), names), key)
            }
            after = page.next
        } while (after != null)
        if (entries.isEmpty()) notFound("shoot.no_files")
        audit.record(
            access.entry(ids, shootId, null, "shoot.downloaded", mapOf("files" to entries.size.toString()), now()),
        )
        return ShootArchive(shoot.shoot.name, entries)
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
        val r = revisions.find(asset.id, revision) ?: notFound("revision.not_found")
        if (kind == ORIGINAL) {
            val key = r.originalKey ?: notFound("asset.not_ready")
            return MediaFile(
                key,
                r.mimeType ?: "application/octet-stream",
                storage.size(key),
                Filenames.downloadName(asset.filename, r.filename),
            )
        }
        val wire = RenditionKind.fromWire(kind) ?: notFound("rendition.not_found")
        val rendition = renditions.find(assetId, revision, wire) ?: notFound("rendition.not_found")
        return MediaFile(rendition.key, rendition.mimeType, storage.size(rendition.key), null)
    }

    companion object {
        const val ORIGINAL = "original"
        private const val LINK_MINUTES = 10L
        private const val ARCHIVE_PAGE = 200
    }
}
