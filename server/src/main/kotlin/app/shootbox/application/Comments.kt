// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.Annotation
import app.shootbox.domain.Asset
import app.shootbox.domain.AssetId
import app.shootbox.domain.Author
import app.shootbox.domain.Comment
import app.shootbox.domain.CommentRules
import app.shootbox.domain.FieldError
import app.shootbox.domain.Shape
import app.shootbox.domain.Timecode
import app.shootbox.domain.ValidationException
import java.time.Clock
import java.time.temporal.ChronoUnit

interface CommentRepository {
    fun create(comment: Comment)

    fun find(id: String): Comment?

    /** Oldest first. */
    fun listForAsset(assetId: AssetId): List<Comment>

    fun update(comment: Comment)

    fun delete(id: String)

    fun countForAsset(assetId: AssetId): Int

    /**
     * Marks the unresolved comments in [ids] that belong to [assetId] as resolved by [revision].
     * Returns how many changed.
     */
    fun resolveByRevision(
        ids: Collection<String>,
        assetId: AssetId,
        revision: Int,
    ): Int

    /** Number of comments per asset. Assets without comments are missing from the map. */
    fun countByAssets(assetIds: Collection<AssetId>): Map<AssetId, Int>

    /** The comments of the guest session [from] become those of the account [to]. */
    fun moveAuthor(
        from: String,
        to: String,
    ): Int
}

interface AnnotationRepository {
    fun create(annotation: Annotation)

    fun find(id: String): Annotation?

    /** Oldest first. */
    fun listForAsset(assetId: AssetId): List<Annotation>

    fun delete(id: String)

    fun countForAsset(assetId: AssetId): Int

    /** The drawings of the guest session [from] become those of the account [to]. */
    fun moveAuthor(
        from: String,
        to: String,
    ): Int
}

data class CommentInput(
    val body: String?,
    val revision: Int?,
    val timecode: Timecode?,
)

data class CommentPatch(
    val body: String? = null,
    val resolved: Boolean? = null,
)

data class AnnotationInput(
    val shape: Shape,
    val note: String?,
    val revision: Int?,
    val timecode: Timecode?,
)

/** What a text or a drawing is attached to, after checking it against the asset and the revisions the actor may use. */
private fun target(
    asset: Asset,
    access: Access,
    seen: RevisionAccess,
    revision: Int?,
    timecode: Timecode?,
    errors: MutableList<FieldError>,
): Int {
    val chosen =
        if (revision == null) {
            seen.current(asset, access)?.number ?: asset.currentRevision
        } else {
            val ok = runCatching { seen.resolve(asset, access, revision) }.isSuccess
            if (!ok) errors += FieldError("revision", "revision.invalid")
            revision
        }
    timecode?.let { CommentRules.checkTimecode(it, asset)?.let(errors::add) }
    return chosen
}

class CommentService(
    private val comments: CommentRepository,
    assets: AssetRepository,
    shoots: ShootRepository,
    revisions: RevisionRepository,
    private val audit: AuditLog,
    private val ids: IdGenerator,
    private val clock: Clock,
    private val limiter: RateLimiter,
) {
    private val gate = AccessGate(assets, shoots)
    private val seen = RevisionAccess(revisions)

    private fun now() = clock.instant().truncatedTo(ChronoUnit.MILLIS)

    /** Guests need the tool on their link. */
    private fun requireTool(access: Access) {
        if (access.guest != null && !access.guest.tools.comments) forbidden("share.tool_disabled")
    }

    fun list(
        actor: Actor,
        assetId: AssetId,
    ): List<Comment> {
        val (asset, access) = gate.asset(actor, assetId)
        requireTool(access)
        val all = comments.listForAsset(asset.id)
        if (access.guest == null) return all
        val shown = seen.visibleNumbers(asset)
        return all.filter { it.revision in shown }
    }

    fun create(
        actor: Actor,
        assetId: AssetId,
        input: CommentInput,
    ): Comment {
        val (asset, access) = gate.asset(actor, assetId)
        requireTool(access)
        val errors = mutableListOf<FieldError>()
        val (body, bodyError) = CommentRules.cleanBody(input.body)
        bodyError?.let(errors::add)
        val revision = target(asset, access, seen, input.revision, input.timecode, errors)
        if (errors.isNotEmpty()) throw ValidationException(errors)
        if (access.guest != null &&
            !limiter.tryAcquire("comment:${access.author.id}")
        ) {
            tooManyRequests("comment.too_many")
        }
        if (comments.countForAsset(asset.id) >= CommentRules.MAX_COMMENTS_PER_ASSET) conflict("comment.limit_reached")
        val comment =
            Comment(ids.newId(), asset.id, revision, access.author, body.orEmpty(), input.timecode, false, now())
        comments.create(comment)
        record(access, asset, "comment.created")
        return comment
    }

    fun update(
        actor: Actor,
        id: String,
        patch: CommentPatch,
    ): Comment {
        val (comment, asset, access) = load(actor, id)
        if (patch.body == null && patch.resolved == null) {
            throw ValidationException(listOf(FieldError("body", "comment.update.empty")))
        }
        val isAuthor = isAuthor(comment.author, access)
        if (patch.body != null && !isAuthor) forbidden("comment.not_author")
        if (patch.resolved != null && !isAuthor && actor !is Actor.Staff) forbidden("comment.not_author")
        val next = changed(comment, patch)
        if (next == comment) return comment
        comments.update(next)
        if (next.resolved !=
            comment.resolved
        ) {
            record(access, asset, if (next.resolved) "comment.resolved" else "comment.reopened")
        }
        if (next.body != comment.body) record(access, asset, "comment.edited")
        return next
    }

    private fun changed(
        comment: Comment,
        patch: CommentPatch,
    ): Comment {
        var next = comment
        if (patch.body != null) {
            val (clean, error) = CommentRules.cleanBody(patch.body)
            error?.let { throw ValidationException(listOf(it)) }
            if (clean != comment.body) next = next.copy(body = clean.orEmpty(), editedAt = now())
        }
        if (patch.resolved == null) return next
        return next.copy(
            resolved = patch.resolved,
            resolvedInRevision = next.resolvedInRevision.takeIf { patch.resolved },
        )
    }

    fun delete(
        actor: Actor,
        id: String,
    ) {
        val (comment, asset, access) = load(actor, id)
        if (!isAuthor(comment.author, access) && actor !is Actor.Staff) forbidden("comment.not_author")
        comments.delete(comment.id)
        record(access, asset, "comment.deleted")
    }

    private fun load(
        actor: Actor,
        id: String,
    ): Triple<Comment, Asset, Access> {
        val comment = comments.find(id) ?: notFound("comment.not_found")
        val (asset, access) =
            try {
                gate.asset(actor, comment.assetId)
            } catch (e: AppException) {
                if (e.kind == FailureKind.NOT_FOUND) notFound("comment.not_found") else throw e
            }
        requireTool(access)
        if (access.guest != null && comment.revision !in seen.visibleNumbers(asset)) notFound("comment.not_found")
        return Triple(comment, asset, access)
    }

    private fun record(
        access: Access,
        asset: Asset,
        action: String,
    ) = audit.record(access.entry(ids, asset.shootId, asset.id, action, mapOf("asset" to asset.filename), now()))
}

class AnnotationService(
    private val annotations: AnnotationRepository,
    assets: AssetRepository,
    shoots: ShootRepository,
    revisions: RevisionRepository,
    private val audit: AuditLog,
    private val ids: IdGenerator,
    private val clock: Clock,
    private val limiter: RateLimiter,
) {
    private val gate = AccessGate(assets, shoots)
    private val seen = RevisionAccess(revisions)

    private fun now() = clock.instant().truncatedTo(ChronoUnit.MILLIS)

    private fun requireTool(access: Access) {
        if (access.guest != null && !access.guest.tools.annotations) forbidden("share.tool_disabled")
    }

    fun list(
        actor: Actor,
        assetId: AssetId,
    ): List<Annotation> {
        val (asset, access) = gate.asset(actor, assetId)
        requireTool(access)
        val all = annotations.listForAsset(asset.id)
        if (access.guest == null) return all
        val shown = seen.visibleNumbers(asset)
        return all.filter { it.revision in shown }
    }

    /** Which of [items] the caller drew: those they can take back. */
    fun authoredBy(
        actor: Actor,
        assetId: AssetId,
        items: List<Annotation>,
    ): Set<String> {
        val (_, access) = gate.asset(actor, assetId)
        return items.filter { isAuthor(it.author, access) }.map { it.id }.toSet()
    }

    fun create(
        actor: Actor,
        assetId: AssetId,
        input: AnnotationInput,
    ): Annotation {
        val (asset, access) = gate.asset(actor, assetId)
        requireTool(access)
        val errors = CommentRules.checkShape(input.shape).toMutableList()
        val (note, noteError) = CommentRules.cleanNote(input.note)
        noteError?.let(errors::add)
        val revision = target(asset, access, seen, input.revision, input.timecode, errors)
        if (errors.isNotEmpty()) throw ValidationException(errors)
        if (access.guest != null &&
            !limiter.tryAcquire("comment:${access.author.id}")
        ) {
            tooManyRequests("comment.too_many")
        }
        if (annotations.countForAsset(asset.id) >=
            CommentRules.MAX_ANNOTATIONS_PER_ASSET
        ) {
            conflict("annotation.limit_reached")
        }
        val a = Annotation(ids.newId(), asset.id, revision, access.author, input.shape, note, input.timecode, now())
        annotations.create(a)
        record(access, asset, "annotation.created")
        return a
    }

    fun delete(
        actor: Actor,
        id: String,
    ) {
        val a = annotations.find(id) ?: notFound("annotation.not_found")
        val (asset, access) =
            try {
                gate.asset(actor, a.assetId)
            } catch (e: AppException) {
                if (e.kind == FailureKind.NOT_FOUND) notFound("annotation.not_found") else throw e
            }
        requireTool(access)
        if (access.guest != null && a.revision !in seen.visibleNumbers(asset)) notFound("annotation.not_found")
        if (!isAuthor(a.author, access) && actor !is Actor.Staff) forbidden("annotation.not_author")
        annotations.delete(a.id)
        record(access, asset, "annotation.deleted")
    }

    private fun record(
        access: Access,
        asset: Asset,
        action: String,
    ) = audit.record(access.entry(ids, asset.shootId, asset.id, action, mapOf("asset" to asset.filename), now()))
}

private fun isAuthor(
    author: Author,
    access: Access,
) = author.kind == access.author.kind && author.id == access.author.id
