// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.Asset
import app.shootbox.domain.AssetId
import app.shootbox.domain.AssetKind
import app.shootbox.domain.AssetState
import app.shootbox.domain.ColorLabel
import app.shootbox.domain.ContentSniffer
import app.shootbox.domain.FieldError
import app.shootbox.domain.Filenames
import app.shootbox.domain.Flag
import app.shootbox.domain.Policy
import app.shootbox.domain.ShootId
import app.shootbox.domain.TEAM_ACTOR
import app.shootbox.domain.ValidationException
import java.io.InputStream
import java.time.Clock
import java.time.Instant
import java.time.temporal.ChronoUnit

/** Result of storing bytes: how many and their SHA-256 (hex). */
data class StoredBlob(
    val size: Long,
    val sha256: String,
)

/**
 * Port for file bytes. Keys are opaque, slash-separated names such as `originals/<shoot>/<asset>/1`.
 * The local-disk adapter must refuse keys that could leave its directory.
 */
interface ObjectStorage {
    /** Stores at most [maxBytes]. Throws [TooLarge] when the stream is longer. Replaces an existing key atomically. */
    fun write(
        key: String,
        input: InputStream,
        maxBytes: Long,
    ): StoredBlob

    /** Joins the parts in order into [destKey] and returns size and hash of the result. */
    fun concat(
        partKeys: List<String>,
        destKey: String,
    ): StoredBlob

    fun open(key: String): InputStream

    /** Reads from [offset]. Used for HTTP range requests. */
    fun open(
        key: String,
        offset: Long,
    ): InputStream

    fun size(key: String): Long

    /** The first [count] bytes, or fewer if the file is shorter. */
    fun head(
        key: String,
        count: Int,
    ): ByteArray

    fun delete(key: String)

    fun deletePrefix(prefix: String)

    class TooLarge : RuntimeException("too large")
}

data class Upload(
    val id: String,
    val assetId: AssetId,
    val shootId: ShootId,
    val size: Long,
    val partSize: Long,
    val expectedSha256: String?,
    val state: UploadState,
    val createdAt: Instant,
)

enum class UploadState { OPEN, COMPLETED, ABORTED }

data class UploadPart(
    val number: Int,
    val size: Long,
    val sha256: String,
)

/** Review filters look at the team review state, the one editors sync with. */
data class AssetFilter(
    val kind: AssetKind? = null,
    val sort: AssetSort = AssetSort.NAME,
    val minStars: Int? = null,
    val label: ColorLabel? = null,
    val flag: Flag? = null,
    val liked: Boolean? = null,
    val hasComments: Boolean? = null,
    /** Whose review marks the filters and sorts look at. */
    val reviewActor: String = TEAM_ACTOR,
    /** Guests only see assets that are ready. */
    val readyOnly: Boolean = false,
)

/** NAME is A to Z. DATE is newest first. STARS and LIKES put the most rated and the liked assets first. */
enum class AssetSort { NAME, DATE, STARS, LIKES }

/** Numbers for the filter panel. They count the whole shoot, whatever filters are set. */
data class AssetCounts(
    val all: Int,
    val starsFourUp: Int,
    val labels: Map<ColorLabel, Int>,
    val flags: Map<Flag, Int>,
    val liked: Int,
    val withComments: Int,
    val video: Int,
)

interface AssetRepository {
    fun create(asset: Asset)

    fun find(
        shootId: ShootId,
        id: AssetId,
    ): Asset?

    /** Looks an asset up by id and checks it belongs to an organization's shoot. */
    fun findById(id: AssetId): Asset?

    fun findForOrg(
        orgId: app.shootbox.domain.OrgId,
        id: AssetId,
    ): Asset?

    fun list(
        shootId: ShootId,
        filter: AssetFilter,
        after: AssetPageKey?,
        limit: Int,
    ): AssetPage

    fun counts(
        shootId: ShootId,
        reviewActor: String = TEAM_ACTOR,
        readyOnly: Boolean = false,
    ): AssetCounts

    fun update(asset: Asset)

    fun delete(id: AssetId)
}

data class AssetPageKey(
    val sortValue: String,
    val id: String,
)

data class AssetPage(
    val items: List<Asset>,
    val next: AssetPageKey?,
)

interface UploadRepository {
    fun create(upload: Upload)

    fun find(id: String): Upload?

    fun setState(
        id: String,
        state: UploadState,
        at: Instant?,
    )

    fun savePart(
        uploadId: String,
        part: UploadPart,
    )

    fun parts(uploadId: String): List<UploadPart>
}

data class UploadInit(
    val filename: String?,
    val size: Long?,
    val contentType: String?,
    val sha256: String?,
)

data class UploadView(
    val upload: Upload,
    val receivedParts: List<Int>,
)

class UploadService(
    private val assets: AssetRepository,
    private val uploads: UploadRepository,
    private val shoots: ShootRepository,
    private val storage: ObjectStorage,
    private val audit: AuditLog,
    private val ids: IdGenerator,
    private val clock: Clock,
    private val onProcessing: (Asset) -> Unit = {},
    private val limits: UploadLimits = UploadLimits(),
) {
    private fun now() = clock.instant().truncatedTo(ChronoUnit.MILLIS)

    private fun requireShoot(
        p: Principal,
        shootId: ShootId,
    ) {
        if (!Policy.canManageShoots(p.user.role)) forbidden()
        if (!p.allowsShoot(shootId)) notFound("shoot.not_found")
        shoots.find(p.user.orgId, shootId) ?: notFound("shoot.not_found")
    }

    private fun requireUpload(
        p: Principal,
        id: String,
    ): Upload {
        val u = uploads.find(id) ?: notFound("upload.not_found")
        requireShoot(p, u.shootId)
        return u
    }

    fun initiate(
        p: Principal,
        shootId: ShootId,
        input: UploadInit,
    ): UploadView {
        requireShoot(p, shootId)
        val filename = input.filename?.let(Filenames::clean)
        val errors =
            buildList {
                if (filename == null) add(FieldError("filename", "upload.filename.invalid"))
                if (input.size == null || input.size <= 0) add(FieldError("size", "upload.size.invalid"))
                if (input.size != null &&
                    input.size > limits.maxFileBytes
                ) {
                    add(FieldError("size", "upload.size.too_large"))
                }
                if (input.contentType.isNullOrBlank()) add(FieldError("contentType", "upload.content_type.required"))
                if (input.sha256 != null &&
                    !SHA256.matches(input.sha256)
                ) {
                    add(FieldError("sha256", "upload.sha256.invalid"))
                }
            }
        if (errors.isNotEmpty()) throw ValidationException(errors)
        val declared =
            input.contentType!!
                .substringBefore(';')
                .trim()
                .lowercase()
        if (declared !in limits.declaredTypes && !isRawName(filename!!)) {
            unsupportedMedia("upload.type_unsupported")
        }
        val at = now()
        val asset =
            Asset(
                id = AssetId(ids.newId()),
                shootId = shootId,
                kind = if (declared.startsWith("video/")) AssetKind.VIDEO else AssetKind.PHOTO,
                filename = filename!!,
                state = AssetState.UPLOADING,
                size = input.size,
                createdBy = p.actor,
                createdAt = at,
            )
        val upload =
            Upload(ids.newId(), asset.id, shootId, input.size!!, limits.partSize, input.sha256, UploadState.OPEN, at)
        assets.create(asset)
        uploads.create(upload)
        audit.record(
            AuditEntry(
                ids.newId(),
                p.user.orgId,
                shootId,
                p.actor,
                "asset.upload_started",
                mapOf(
                    "filename" to filename,
                ),
                at,
            ),
        )
        return UploadView(upload, emptyList())
    }

    fun status(
        p: Principal,
        id: String,
    ): UploadView {
        val u = requireUpload(p, id)
        return UploadView(u, uploads.parts(id).map { it.number })
    }

    fun putPart(
        p: Principal,
        id: String,
        number: Int,
        body: InputStream,
    ): UploadPart {
        val u = requireUpload(p, id)
        if (u.state != UploadState.OPEN) conflict("upload.not_open")
        val expectedParts = ((u.size + u.partSize - 1) / u.partSize).toInt()
        if (number !in
            1..expectedParts
        ) {
            invalidField("partNumber", "upload.part.out_of_range")
        }
        val max = if (number == expectedParts) u.size - u.partSize * (expectedParts - 1) else u.partSize
        val blob =
            try {
                storage.write(partKey(id, number), body, max)
            } catch (_: ObjectStorage.TooLarge) {
                payloadTooLarge("upload.part.too_large")
            }
        if (blob.size != max) {
            storage.delete(partKey(id, number))
            invalidField("body", "upload.part.wrong_size")
        }
        val part = UploadPart(number, blob.size, blob.sha256)
        uploads.savePart(id, part)
        return part
    }

    fun complete(
        p: Principal,
        id: String,
    ): Asset {
        val u = requireUpload(p, id)
        if (u.state != UploadState.OPEN) conflict("upload.not_open")
        val parts = uploads.parts(id).sortedBy { it.number }
        val expectedParts = ((u.size + u.partSize - 1) / u.partSize).toInt()
        if (parts.map { it.number } != (1..expectedParts).toList() || parts.sumOf { it.size } != u.size) {
            conflict("upload.incomplete")
        }
        val asset = assets.find(u.shootId, u.assetId) ?: notFound("asset.not_found")
        val key = originalKey(u.shootId, asset.id, 1)
        val blob = storage.concat(parts.map { partKey(id, it.number) }, key)
        val rejected = rejection(u, asset, blob, key)
        if (rejected != null) {
            storage.delete(key)
            storage.deletePrefix(partPrefix(id))
            assets.delete(asset.id)
            uploads.setState(id, UploadState.ABORTED, now())
            throw rejected
        }
        val type = ContentSniffer.sniff(storage.head(key, ContentSniffer.HEADER_BYTES), asset.filename)!!
        val done =
            asset.copy(
                kind = type.kind,
                state = AssetState.PROCESSING,
                mimeType = type.mime,
                size = blob.size,
                originalKey = key,
                sha256 = blob.sha256,
            )
        assets.update(done)
        uploads.setState(id, UploadState.COMPLETED, now())
        storage.deletePrefix(partPrefix(id))
        audit.record(
            AuditEntry(
                ids.newId(),
                p.user.orgId,
                u.shootId,
                p.actor,
                "asset.uploaded",
                mapOf(
                    "filename" to asset.filename,
                ),
                now(),
            ),
        )
        onProcessing(done)
        return done
    }

    private fun rejection(
        u: Upload,
        asset: Asset,
        blob: StoredBlob,
        key: String,
    ): AppException? {
        val type = ContentSniffer.sniff(storage.head(key, ContentSniffer.HEADER_BYTES), asset.filename)
        return when {
            u.expectedSha256 != null && !u.expectedSha256.equals(blob.sha256, ignoreCase = true) ->
                AppException(FailureKind.CONFLICT, "upload.checksum_mismatch")
            type == null -> AppException(FailureKind.UNSUPPORTED_MEDIA, "upload.type_unsupported")
            type.kind != asset.kind -> AppException(FailureKind.UNSUPPORTED_MEDIA, "upload.type_mismatch")
            else -> null
        }
    }

    private fun isRawName(name: String) = name.substringAfterLast('.', "").lowercase() in RAW_EXTENSIONS

    companion object {
        private val SHA256 = Regex("^[a-fA-F0-9]{64}$")
        private val RAW_EXTENSIONS = setOf("cr2", "cr3", "nef", "nrw", "arw", "dng", "raf", "orf", "rw2", "pef", "srw")

        fun partKey(
            uploadId: String,
            number: Int,
        ) = "uploads/$uploadId/$number"

        fun partPrefix(uploadId: String) = "uploads/$uploadId"

        fun originalKey(
            shootId: ShootId,
            assetId: AssetId,
            revision: Int,
        ) = "originals/${shootId.value}/${assetId.value}/$revision"
    }
}

private const val KIB = 1024L
private const val MIB = KIB * KIB
private const val GIB = MIB * KIB
private const val DEFAULT_MAX_FILE = 10 * GIB
private const val DEFAULT_PART = 8 * MIB

data class UploadLimits(
    val maxFileBytes: Long = DEFAULT_MAX_FILE,
    val partSize: Long = DEFAULT_PART,
    val declaredTypes: Set<String> =
        setOf(
            "image/jpeg",
            "image/png",
            "image/tiff",
            "video/mp4",
            "video/quicktime",
            "application/octet-stream",
        ),
)

/** An asset with its team review state, if anyone has marked it. */
data class AssetView(
    val asset: Asset,
    val review: ReviewRecord?,
    val comments: Int = 0,
)

data class AssetListing(
    val items: List<AssetView>,
    val next: AssetPageKey?,
    /** Only on the first page (no cursor). */
    val counts: AssetCounts?,
)

class AssetService(
    private val assets: AssetRepository,
    private val shoots: ShootRepository,
    private val storage: ObjectStorage,
    private val audit: AuditLog,
    private val ids: IdGenerator,
    private val clock: Clock,
    private val reviews: ReviewRepository,
    private val comments: CommentRepository,
) {
    private val gate = AccessGate(assets, shoots)

    private fun now() = clock.instant().truncatedTo(ChronoUnit.MILLIS)

    fun list(
        p: Principal,
        shootId: ShootId,
        filter: AssetFilter,
        after: AssetPageKey?,
        limit: Int,
    ): AssetListing = list(Actor.Staff(p), shootId, filter, after, limit)

    fun list(
        actor: Actor,
        shootId: ShootId,
        filter: AssetFilter,
        after: AssetPageKey?,
        limit: Int,
    ): AssetListing {
        val access = gate.shoot(actor, shootId)
        val scoped = filter.copy(reviewActor = access.reviewActor, readyOnly = access.guest != null)
        val page = assets.list(shootId, scoped, after, limit.coerceIn(1, MAX_LIMIT))
        val ids = page.items.map { it.id }
        val marks = reviews.findMany(ids, access.reviewActor)
        val counts = if (access.guest?.tools?.comments == false) emptyMap() else comments.countByAssets(ids)
        return AssetListing(
            page.items.map { AssetView(it, marks[it.id], counts[it.id] ?: 0) },
            page.next,
            if (after == null) assets.counts(shootId, access.reviewActor, access.guest != null) else null,
        )
    }

    fun get(
        p: Principal,
        id: AssetId,
    ): Asset = gate.asset(Actor.Staff(p), id).first

    fun view(
        p: Principal,
        id: AssetId,
    ): AssetView = view(Actor.Staff(p), id)

    fun view(
        actor: Actor,
        id: AssetId,
    ): AssetView {
        val (asset, access) = gate.asset(actor, id)
        val count = if (access.guest?.tools?.comments == false) 0 else comments.countForAsset(asset.id)
        return AssetView(asset, reviews.find(asset.id, access.reviewActor), count)
    }

    fun delete(
        p: Principal,
        id: AssetId,
    ) {
        if (!Policy.canManageShoots(p.user.role)) forbidden()
        val a = get(p, id)
        a.originalKey?.let { storage.deletePrefix(it.substringBeforeLast('/')) }
        storage.deletePrefix("renditions/${a.shootId.value}/${a.id.value}")
        assets.delete(a.id)
        audit.record(
            AuditEntry(
                ids.newId(),
                p.user.orgId,
                a.shootId,
                p.actor,
                "asset.deleted",
                mapOf(
                    "filename" to a.filename,
                ),
                now(),
            ),
        )
    }

    companion object {
        const val MAX_LIMIT = 200
    }
}
