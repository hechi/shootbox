// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.Asset
import app.shootbox.domain.AssetId
import app.shootbox.domain.AssetState
import app.shootbox.domain.FieldError
import app.shootbox.domain.Filenames
import app.shootbox.domain.Policy
import app.shootbox.domain.Revision
import app.shootbox.domain.RevisionRules
import app.shootbox.domain.RevisionState
import app.shootbox.domain.ValidationException
import java.time.Clock
import java.time.Instant
import java.time.temporal.ChronoUnit

interface RevisionRepository {
    /** Returns false if the number is taken. */
    fun create(revision: Revision): Boolean

    fun find(
        assetId: AssetId,
        number: Int,
    ): Revision?

    /** Oldest first. */
    fun listForAsset(assetId: AssetId): List<Revision>

    fun update(revision: Revision)

    fun delete(
        assetId: AssetId,
        number: Int,
    )

    /** For each asset, its newest revision that is ready and visible to clients. */
    fun latestVisible(assetIds: Collection<AssetId>): Map<AssetId, Revision>
}

/** Which revision an actor sees. Staff see the newest finished one. Guests see the newest one shown to clients. */
class RevisionAccess(
    private val revisions: RevisionRepository,
) {
    fun current(
        asset: Asset,
        access: Access,
    ): Revision? =
        if (access.guest == null) {
            revisions.find(asset.id, asset.currentRevision)
        } else {
            revisions.latestVisible(listOf(asset.id))[asset.id]
        }

    /** A revision the actor may use. Guests only get finished ones that are shown to clients. */
    fun resolve(
        asset: Asset,
        access: Access,
        requested: Int?,
    ): Revision {
        if (requested == null) return current(asset, access) ?: notFound("revision.not_found")
        val r = revisions.find(asset.id, requested) ?: notFound("revision.not_found")
        if (access.guest != null && r.number !in visibleNumbers(asset)) notFound("revision.not_found")
        return r
    }

    /** The numbers of revisions guests may see, for filtering comments and annotations. */
    fun visibleNumbers(asset: Asset): Set<Int> =
        forGuests(asset, revisions.listForAsset(asset.id)).map { it.number }.toSet()

    companion object {
        fun seenByGuests(r: Revision) = r.visibleToClient && r.state == RevisionState.READY

        /**
         * The revisions guests see: finished and shown to clients, and of those only the newest one when the
         * photographer keeps the earlier versions to the team.
         */
        fun forGuests(
            asset: Asset,
            all: List<Revision>,
        ): List<Revision> {
            val shown = all.filter(::seenByGuests)
            if (asset.earlierVersionsVisible) return shown
            return listOfNotNull(shown.maxByOrNull { it.number })
        }
    }
}

enum class RevisionStatus { AWAITING_APPROVAL, CHANGES_REQUESTED, APPROVED }

/** A revision with what the history screen shows next to it. */
data class RevisionDetail(
    val revision: Revision,
    val status: RevisionStatus,
    val commentCount: Int,
    val openCommentCount: Int,
)

data class ChangelogItem(
    val at: Instant,
    val actor: String,
    val code: String,
    val summary: String,
    val revision: Int,
)

data class RevisionRequest(
    val label: String?,
    val note: String?,
    val notifyClient: Boolean?,
    val visibleToClient: Boolean?,
    val resolvesCommentIds: List<String>?,
    val upload: UploadInit?,
)

data class RevisionStarted(
    val revision: Revision,
    val upload: UploadView,
)

class RevisionService(
    private val revisions: RevisionRepository,
    private val assets: AssetRepository,
    shoots: ShootRepository,
    private val comments: CommentRepository,
    private val uploads: UploadService,
    private val audit: AuditLog,
    private val ids: IdGenerator,
    private val clock: Clock,
) {
    private val gate = AccessGate(assets, shoots)
    private val seen = RevisionAccess(revisions)

    private fun now() = clock.instant().truncatedTo(ChronoUnit.MILLIS)

    /** Newest first. Guests get the finished revisions that are shown to them. */
    fun list(
        actor: Actor,
        assetId: AssetId,
    ): List<RevisionDetail> {
        val (asset, access) = gate.asset(actor, assetId)
        val talk = comments.listForAsset(asset.id).groupBy { it.revision }
        val all = revisions.listForAsset(asset.id)
        return (if (access.guest == null) all else RevisionAccess.forGuests(asset, all))
            .map { detail(it, talk[it.number].orEmpty()) }
            .sortedByDescending { it.revision.number }
    }

    private fun detail(
        r: Revision,
        said: List<app.shootbox.domain.Comment>,
    ): RevisionDetail {
        val open = said.filter { !it.resolved }
        val status =
            when {
                r.approved -> RevisionStatus.APPROVED
                open.any { it.author.isClient } -> RevisionStatus.CHANGES_REQUESTED
                else -> RevisionStatus.AWAITING_APPROVAL
            }
        return RevisionDetail(r, status, said.size, open.size)
    }

    fun start(
        p: Principal,
        assetId: AssetId,
        input: RevisionRequest,
    ): RevisionStarted {
        if (!Policy.canManageShoots(p.user.role)) forbidden()
        val (asset, _) = gate.asset(Actor.Staff(p), assetId)
        if (asset.state != AssetState.READY) conflict("asset.not_ready")
        val init = checked(asset, input)
        val existing = revisions.listForAsset(asset.id)
        if (existing.size >= RevisionRules.MAX_REVISIONS) conflict("revision.limit_reached")
        val number = (existing.maxOfOrNull { it.number } ?: 0) + 1
        val revision = newRevision(p, asset, number, input, init)
        if (!revisions.create(revision)) conflict("revision.busy")
        val upload = startUpload(p, asset, revision, init)
        audit.record(
            AuditEntry(
                ids.newId(),
                p.user.orgId,
                asset.shootId,
                p.actor,
                "revision.created",
                mapOf(
                    "asset" to asset.filename,
                    "revision" to number.toString(),
                    // The client feed only shows new revisions that the photographer wants clients to hear about.
                    "notify" to (revision.notifyClient && revision.visibleToClient).toString(),
                    "label" to revision.label.orEmpty(),
                ),
                now(),
                p.user.id.value,
                ActorKind.TEAM,
                asset.id.value,
            ),
        )
        return RevisionStarted(revision, upload)
    }

    /** Checks label, note and the comments to resolve. Returns the file to upload. */
    private fun checked(
        asset: Asset,
        input: RevisionRequest,
    ): UploadInit {
        val errors = mutableListOf<FieldError>()
        if (input.upload == null) errors += FieldError("upload", "revision.upload.required")
        listOf(RevisionRules.cleanLabel(input.label), RevisionRules.cleanNote(input.note)).forEach { (_, e) ->
            e?.let(errors::add)
        }
        errors += checkComments(asset, input.resolvesCommentIds.orEmpty().distinct())
        if (errors.isNotEmpty() || input.upload == null) throw ValidationException(errors)
        return input.upload
    }

    private fun newRevision(
        p: Principal,
        asset: Asset,
        number: Int,
        input: RevisionRequest,
        init: UploadInit,
    ) = Revision(
        asset.id,
        number,
        RevisionRules.cleanLabel(input.label).first,
        RevisionRules.cleanNote(input.note).first,
        init.filename?.let(Filenames::clean) ?: asset.filename,
        RevisionState.UPLOADING,
        false,
        null,
        null,
        p.actor,
        now(),
        input.visibleToClient ?: true,
        input.notifyClient ?: true,
        input.resolvesCommentIds.orEmpty().distinct(),
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
    )

    /** Starts the upload. If the file is refused, the revision row is taken back. */
    private fun startUpload(
        p: Principal,
        asset: Asset,
        revision: Revision,
        init: UploadInit,
    ): UploadView =
        try {
            uploads.initiateFor(p, asset, revision.number, init)
        } catch (
            @Suppress("SwallowedException") e: ValidationException,
        ) {
            // Same errors, with the field names of this request.
            revisions.delete(asset.id, revision.number)
            throw ValidationException(e.errors.map { FieldError("upload.${it.field}", it.code) })
        } catch (e: AppException) {
            revisions.delete(asset.id, revision.number)
            throw e
        }

    private fun checkComments(
        asset: Asset,
        commentIds: List<String>,
    ): List<FieldError> {
        if (commentIds.size >
            RevisionRules.MAX_RESOLVES
        ) {
            return listOf(FieldError("resolvesCommentIds", "revision.resolves.too_many"))
        }
        return commentIds.mapIndexedNotNull { i, id ->
            val c = comments.find(id)
            if (c == null ||
                c.assetId != asset.id
            ) {
                FieldError("resolvesCommentIds[$i]", "revision.resolves.unknown")
            } else {
                null
            }
        }
    }

    fun approve(
        p: Principal,
        assetId: AssetId,
        number: Int,
    ): RevisionDetail = approve(Actor.Staff(p), assetId, number)

    /**
     * Team members approve any revision. A guest approves a revision shown to them, if their link and the shoot allow
     * approvals. It is safe to repeat.
     */
    fun approve(
        actor: Actor,
        assetId: AssetId,
        number: Int,
    ): RevisionDetail {
        val (asset, access) = gate.asset(actor, assetId)
        if (actor is Actor.Staff && !Policy.canManageShoots(actor.principal.user.role)) forbidden()
        if (access.guest != null && !access.guest.tools.approvals) forbidden("share.tool_disabled")
        val r = seen.resolve(asset, access, number)
        if (r.state != RevisionState.READY) conflict("revision.not_ready")
        var current = r
        if (!r.approved) {
            current =
                r.copy(approved = true, approvedAt = now(), approvedBy = access.name, approvedById = access.author.id)
            revisions.update(current)
            audit.record(
                access.entry(
                    ids,
                    asset.shootId,
                    asset.id,
                    "revision.approved",
                    mapOf(
                        "asset" to asset.filename,
                        "revision" to number.toString(),
                    ),
                    now(),
                ),
            )
        }
        return detail(current, comments.listForAsset(asset.id).filter { it.revision == number })
    }

    /**
     * Takes an approval back. Team members may withdraw any approval. A client only their own, and only while they may
     * approve. It is safe to repeat.
     */
    fun withdraw(
        actor: Actor,
        assetId: AssetId,
        number: Int,
    ): RevisionDetail {
        val (asset, access) = gate.asset(actor, assetId)
        if (actor is Actor.Staff && !Policy.canManageShoots(actor.principal.user.role)) forbidden()
        if (access.guest != null && !access.guest.tools.approvals) forbidden("share.tool_disabled")
        val r = seen.resolve(asset, access, number)
        var current = r
        if (r.approved) {
            if (access.guest != null && r.approvedById != access.author.id) forbidden("revision.not_approver")
            current = r.copy(approved = false, approvedAt = null, approvedBy = null, approvedById = null)
            revisions.update(current)
            val data = mapOf("asset" to asset.filename, "revision" to number.toString())
            audit.record(access.entry(ids, asset.shootId, asset.id, "revision.approval_withdrawn", data, now()))
        }
        return detail(current, comments.listForAsset(asset.id).filter { it.revision == number })
    }

    /** What happened to this asset, newest first. Guests only see revisions that are shown to them. */
    fun changelog(
        actor: Actor,
        assetId: AssetId,
    ): List<ChangelogItem> {
        val (asset, access) = gate.asset(actor, assetId)
        val every = revisions.listForAsset(asset.id)
        val all = if (access.guest == null) every else RevisionAccess.forGuests(asset, every)
        val items =
            all.flatMap { r ->
                val created =
                    if (r.number == 1) {
                        ChangelogItem(r.createdAt, r.createdBy, "changelog.original_uploaded", "Original uploaded", 1)
                    } else {
                        val what = r.label?.let { ": $it" }.orEmpty()
                        ChangelogItem(
                            r.createdAt,
                            r.createdBy,
                            "changelog.revision_added",
                            "Revision ${r.number} added$what",
                            r.number,
                        )
                    }
                val approved =
                    if (r.approved && r.approvedAt != null) {
                        ChangelogItem(
                            r.approvedAt,
                            r.approvedBy.orEmpty(),
                            "changelog.revision_approved",
                            "Revision ${r.number} approved",
                            r.number,
                        )
                    } else {
                        null
                    }
                listOfNotNull(created, approved)
            }
        return items.sortedWith(compareByDescending<ChangelogItem> { it.at }.thenByDescending { it.revision })
    }
}
