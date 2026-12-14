// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.ApplyResult
import app.shootbox.domain.Asset
import app.shootbox.domain.AssetId
import app.shootbox.domain.ClientFeedback
import app.shootbox.domain.ColorLabel
import app.shootbox.domain.FieldError
import app.shootbox.domain.Flag
import app.shootbox.domain.Optional
import app.shootbox.domain.Policy
import app.shootbox.domain.Resolution
import app.shootbox.domain.ReviewChange
import app.shootbox.domain.ReviewRollup
import app.shootbox.domain.ReviewState
import app.shootbox.domain.ReviewTools
import app.shootbox.domain.ShootId
import app.shootbox.domain.TEAM_ACTOR
import app.shootbox.domain.ValidationException
import java.time.Clock
import java.time.Instant
import java.time.temporal.ChronoUnit

/** A stored review state with who changed it and when. [updatedAt] is null for an asset nobody has marked yet. */
data class ReviewRecord(
    val assetId: AssetId,
    val state: ReviewState,
    val updatedAt: Instant? = null,
    val updatedBy: String? = null,
)

/** A review record with the file it belongs to, so editors can match files by name. */
data class ReviewDeltaRow(
    val record: ReviewRecord,
    val filename: String,
    val contentHash: String?,
)

data class ReviewPullFilter(
    val minStars: Int? = null,
    /** Files with any of these colors. */
    val labels: Set<ColorLabel>? = null,
    val flag: Flag? = null,
)

/** What the clients chose, for the team's views. Not the team's own marks. */
interface ClientFeedbackRepository {
    /**
     * What the clients chose on these assets, without the team's marks. [actor] limits it to one client. Assets
     * the clients did not mark are missing from the map.
     */
    fun clientFeedback(
        assetIds: Collection<AssetId>,
        actor: String?,
    ): Map<AssetId, ClientFeedback>

    /** Which files the clients marked and how many each client did. For the team's filter panel. */
    fun clientMarks(shootId: ShootId): ClientMarks

    /** The clients of a shoot: people on a client link whose session is still good at [now], oldest first. */
    fun clientsOf(
        shootId: ShootId,
        now: Instant,
    ): List<ReviewClient>
}

interface ReviewRepository : ClientFeedbackRepository {
    fun find(
        assetId: AssetId,
        actor: String,
    ): ReviewRecord?

    /** The records of these assets for one actor. Assets nobody marked are missing from the map. */
    fun findMany(
        assetIds: Collection<AssetId>,
        actor: String,
    ): Map<AssetId, ReviewRecord>

    /**
     * Writes [record] only if the stored version is still [expectedVersion] (0 when there is no row yet).
     * Returns false when somebody else wrote first. The caller reloads and decides again.
     */
    fun save(
        actor: String,
        record: ReviewRecord,
        expectedVersion: Long,
    ): Boolean

    /**
     * The effective state of the shoot's assets that were marked by anybody at or after [sinceMs] (all if null),
     * oldest first. The version is the team's, which is what [save] checks. Filters apply to the effective state.
     */
    fun changedSince(
        shootId: ShootId,
        sinceMs: Long?,
        filter: ReviewPullFilter,
    ): List<ReviewDeltaRow>

    /** What the assets look like to the photographer. Assets nobody marked are missing from the map. */
    fun rollups(assetIds: Collection<AssetId>): Map<AssetId, ReviewRollup>

    /** Everybody's marks on one asset, newest first. */
    fun picks(assetId: AssetId): List<ReviewPick>

    /** Works out the rollup of assets that have marks but no rollup yet. Returns how many it made. */
    fun rebuildMissingSummaries(): Int

    /**
     * Gives the marks of [from] to [to]. Where both marked the same asset the newer mark stays. Returns the number of
     * assets that had marks of [from].
     */
    fun moveActor(
        from: String,
        to: String,
    ): Int
}

/** A client of a shoot. [id] is what their marks are stored under: the account if they claimed the session. */
data class ReviewClient(
    val id: String,
    val name: String,
)

/** Everybody's marks on one asset and what the clients chose together. [quiet] are the clients who marked nothing. */
data class AssetPicks(
    val items: List<ReviewPick>,
    val feedback: ClientFeedback,
    val clients: Int,
    val quiet: List<String>,
)

/** One person's marks on an asset. [actorId] is [TEAM_ACTOR] for the photographer's team, else a guest session. */
data class ReviewPick(
    val actorId: String,
    val record: ReviewRecord,
)

/** One change pushed by an editor. */
data class ReviewChangeRequest(
    val assetId: AssetId,
    val baseVersion: Long,
    val change: ReviewChange,
)

data class ReviewConflict(
    val local: ReviewChangeRequest,
    val remote: ReviewRecord,
)

data class ReviewApplyOutcome(
    val applied: List<ReviewRecord>,
    val conflicts: List<ReviewConflict>,
)

data class ReviewPull(
    val items: List<ReviewDeltaRow>,
    /** Epoch milliseconds to send as `since` next time. The next pull may repeat the newest items. */
    val cursorMs: Long,
)

/**
 * Review marks on assets. Staff marks (the web app, the CLI and editors) share one state per asset under
 * [TEAM_ACTOR]. The shoot's tool switches (stars, labels, ...) limit what clients may do and are enforced when
 * clients can mark. They do not limit the photographer.
 */
class ReviewService(
    private val reviews: ReviewRepository,
    private val assets: AssetRepository,
    private val shoots: ShootRepository,
    private val audit: AuditLog,
    private val ids: IdGenerator,
    private val clock: Clock,
    private val selectionLimiter: RateLimiter? = null,
) {
    private val gate = AccessGate(assets, shoots)

    /**
     * A client says they are done picking. The photographer hears it in the activity feed and live, with the number
     * of files the client marked. The marks stay open to change: sending again later is fine.
     */
    fun sendSelection(
        actor: Actor,
        shootId: ShootId,
    ): Int {
        val access = gate.shoot(actor, shootId)
        val guest = access.guest ?: forbidden("selection.guests_only")
        if (selectionLimiter?.tryAcquire("selection:${guest.sessionId}") == false) tooManyRequests("selection.too_many")
        val marked = assets.counts(shootId, access.reviewActor, readyOnly = true).marked
        audit.record(access.entry(ids, shootId, null, "selection.sent", mapOf("files" to marked.toString()), now()))
        return marked
    }

    private fun now() = clock.instant().truncatedTo(ChronoUnit.MILLIS)

    private fun requireWrite(p: Principal) {
        if (!Policy.canManageShoots(p.user.role)) forbidden()
    }

    private fun requireShoot(
        p: Principal,
        shootId: ShootId,
    ) {
        if (!p.allowsShoot(shootId)) notFound("shoot.not_found")
        shoots.find(p.user.orgId, shootId) ?: notFound("shoot.not_found")
    }

    fun set(
        p: Principal,
        assetId: AssetId,
        change: ReviewChange,
    ): ReviewRecord = set(Actor.Staff(p), assetId, change)

    /**
     * Sets part of the review state, whatever its current version. Setting the same value again changes nothing.
     * Staff write the shared team state. A guest writes their own, and only with the tools their link allows.
     */
    fun set(
        actor: Actor,
        assetId: AssetId,
        change: ReviewChange,
    ): ReviewRecord {
        if (actor is Actor.Staff) requireWrite(actor.principal)
        val (asset, access) = gate.asset(actor, assetId)
        access.guest?.let { requireTools(it.tools, change) }
        val result = write(access, asset, ReviewChangeRequest(asset.id, Long.MAX_VALUE, change), Resolution.REPORT)
        val done = result as Written.Done
        if (done.changed) record(access, asset, "review.changed", describe(change, done.record))
        return done.record
    }

    private fun requireTools(
        tools: ReviewTools,
        change: ReviewChange,
    ) {
        val allowed =
            (change.stars == null || tools.stars) &&
                (change.labels == null || tools.colorLabels) &&
                (change.flag is Optional.Unchanged || tools.flags) &&
                (change.liked == null || tools.likes)
        if (!allowed) forbidden("share.tool_disabled")
    }

    /** Who marked this asset how and what the clients chose together. For team members. */
    fun picks(
        p: Principal,
        assetId: AssetId,
    ): AssetPicks {
        val (asset, _) = gate.asset(Actor.Staff(p), assetId)
        val items = reviews.picks(asset.id)
        val byClient = items.filter { it.actorId != TEAM_ACTOR }
        val clients = reviews.clientsOf(asset.shootId, now())
        val marked = byClient.filter { it.record.state.isMarked() }.map { it.actorId }.toSet()
        return AssetPicks(
            items,
            ClientFeedback.of(byClient.map { it.record.state }),
            clients.size,
            clients.filter { it.id !in marked }.map { it.name },
        )
    }

    fun pull(
        p: Principal,
        shootId: ShootId,
        sinceMs: Long?,
        filter: ReviewPullFilter,
    ): ReviewPull {
        if (!Policy.canViewShoots(p.user.role)) forbidden()
        requireShoot(p, shootId)
        val rows = reviews.changedSince(shootId, sinceMs, filter)
        val cursor = rows.mapNotNull { it.record.updatedAt?.toEpochMilli() }.maxOrNull() ?: sinceMs ?: 0L
        return ReviewPull(rows, cursor)
    }

    fun apply(
        p: Principal,
        shootId: ShootId,
        resolution: Resolution,
        changes: List<ReviewChangeRequest>,
    ): ReviewApplyOutcome {
        requireWrite(p)
        requireShoot(p, shootId)
        val byId = validate(shootId, changes)
        val staff = staffAccess(p)
        val applied = mutableListOf<ReviewRecord>()
        val conflicts = mutableListOf<ReviewConflict>()
        var changed = 0
        for (request in changes) {
            when (val r = write(staff, byId.getValue(request.assetId), request, resolution)) {
                is Written.Done -> {
                    applied += r.record
                    if (r.changed) changed++
                }
                is Written.Stale ->
                    if (resolution == Resolution.PREFER_REMOTE) {
                        applied += r.remote
                    } else {
                        conflicts += ReviewConflict(request, r.remote)
                    }
            }
        }
        audit.record(
            AuditEntry(
                ids.newId(),
                p.user.orgId,
                shootId,
                p.actor,
                "review.applied",
                mapOf(
                    "changes" to changes.size.toString(),
                    "changed" to changed.toString(),
                    "conflicts" to conflicts.size.toString(),
                    "resolution" to resolution.name.lowercase().replace('_', '-'),
                ),
                now(),
            ),
        )
        return ReviewApplyOutcome(applied, conflicts)
    }

    private fun validate(
        shootId: ShootId,
        changes: List<ReviewChangeRequest>,
    ): Map<AssetId, Asset> {
        if (changes.size >
            MAX_CHANGES
        ) {
            throw ValidationException(listOf(FieldError("changes", "review.changes.too_many")))
        }
        val errors = mutableListOf<FieldError>()
        val found = mutableMapOf<AssetId, Asset>()
        changes.forEachIndexed { i, c ->
            when {
                c.assetId in found -> errors += FieldError("changes[$i].assetId", "review.asset.duplicate")
                else ->
                    assets.find(shootId, c.assetId)?.let { found[c.assetId] = it }
                        ?: run { errors += FieldError("changes[$i].assetId", "review.asset.unknown") }
            }
            if (c.baseVersion < 0) errors += FieldError("changes[$i].baseVersion", "review.base_version.invalid")
        }
        if (errors.isNotEmpty()) throw ValidationException(errors)
        return found
    }

    private sealed interface Written {
        data class Done(
            val record: ReviewRecord,
            val changed: Boolean,
        ) : Written

        data class Stale(
            val remote: ReviewRecord,
        ) : Written
    }

    /** Decides with the domain rules and stores with a compare-and-set. If another writer is faster, decide again. */
    private fun write(
        access: Access,
        asset: Asset,
        request: ReviewChangeRequest,
        resolution: Resolution,
    ): Written {
        repeat(MAX_ATTEMPTS) {
            val stored = reviews.find(asset.id, access.reviewActor)
            val current = stored?.state ?: ReviewState()
            when (val r = current.apply(request.change, request.baseVersion, resolution)) {
                is ApplyResult.Conflict -> return Written.Stale(stored ?: ReviewRecord(asset.id, current))
                is ApplyResult.Applied -> {
                    if (r.state == current) return Written.Done(stored ?: ReviewRecord(asset.id, current), false)
                    val record = ReviewRecord(asset.id, r.state, now(), access.name)
                    if (reviews.save(access.reviewActor, record, current.version)) return Written.Done(record, true)
                }
            }
        }
        conflict("review.busy")
    }

    private fun record(
        access: Access,
        asset: Asset,
        action: String,
        data: Map<String, String>,
    ) = audit.record(access.entry(ids, asset.shootId, asset.id, action, data + ("asset" to asset.filename), now()))

    /**
     * What the audit log keeps about a mark: the version and the fields that changed. `group` lets the activity feed
     * merge many marks of the same kind, such as "tagged 3 photos green".
     */
    private fun describe(
        change: ReviewChange,
        record: ReviewRecord,
    ): Map<String, String> {
        val state = record.state
        val fields = mutableListOf<String>()
        val data = mutableMapOf("version" to state.version.toString())
        if (change.stars != null) {
            fields += "stars"
            data["stars"] = state.stars.value.toString()
        }
        if (change.labels != null) {
            fields += "labels:${state.labels.joinToString("+") { it.name.lowercase() }.ifEmpty { "none" }}"
        }
        if (change.flag is Optional.Set) fields += "flag:${state.flag?.name?.lowercase() ?: "none"}"
        if (change.liked != null) fields += "liked:${state.liked}"
        data["fields"] = fields.joinToString(",")
        data["group"] = fields.joinToString(",")
        return data
    }

    companion object {
        const val MAX_CHANGES = 1000
        private const val MAX_ATTEMPTS = 5
    }
}
