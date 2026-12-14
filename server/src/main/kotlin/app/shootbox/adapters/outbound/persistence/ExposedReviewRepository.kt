// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.persistence

import app.shootbox.application.ClientFeedbackRepository
import app.shootbox.application.ReviewDeltaRow
import app.shootbox.application.ReviewPick
import app.shootbox.application.ReviewPullFilter
import app.shootbox.application.ReviewRecord
import app.shootbox.application.ReviewRepository
import app.shootbox.domain.AssetId
import app.shootbox.domain.Flag
import app.shootbox.domain.Pick
import app.shootbox.domain.ReviewRollup
import app.shootbox.domain.ReviewState
import app.shootbox.domain.ShootId
import app.shootbox.domain.Stars
import app.shootbox.domain.TEAM_ACTOR
import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.bitwiseAnd
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greaterEq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.neq
import org.jetbrains.exposed.v1.core.notInSubQuery
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import org.jetbrains.exposed.v1.jdbc.upsert
import java.time.Instant

class ExposedReviewRepository(
    private val db: Database,
) : ReviewRepository,
    ClientFeedbackRepository by ExposedClientFeedback(db) {
    override fun find(
        assetId: AssetId,
        actor: String,
    ): ReviewRecord? =
        transaction(db) {
            ReviewStates
                .selectAll()
                .where { (ReviewStates.assetId eq assetId.value) and (ReviewStates.actorId eq actor) }
                .singleOrNull()
                ?.toRecord()
        }

    override fun findMany(
        assetIds: Collection<AssetId>,
        actor: String,
    ): Map<AssetId, ReviewRecord> =
        if (assetIds.isEmpty()) {
            emptyMap()
        } else {
            transaction(db) {
                ReviewStates
                    .selectAll()
                    .where {
                        (ReviewStates.assetId inList assetIds.map { it.value }) and (ReviewStates.actorId eq actor)
                    }.map { it.toRecord() }
                    .associateBy { it.assetId }
            }
        }

    override fun save(
        actor: String,
        record: ReviewRecord,
        expectedVersion: Long,
    ): Boolean {
        val saved =
            if (expectedVersion == 0L) insertFirst(actor, record) else updateIfCurrent(actor, record, expectedVersion)
        if (saved) refresh(record.assetId)
        return saved
    }

    /** Only one process writes, so one lock keeps two refreshes of an asset from overtaking each other. */
    private val refreshLock = Any()

    /** Works out the rollup of one asset again from all its marks. */
    override fun moveActor(
        from: String,
        to: String,
    ): Int {
        val assets =
            transaction(db) {
                val mine =
                    ReviewStates
                        .selectAll()
                        .where { ReviewStates.actorId eq from }
                        .map { it[ReviewStates.assetId] to it[ReviewStates.updatedAt] }
                for ((asset, at) in mine) {
                    val other =
                        ReviewStates
                            .selectAll()
                            .where { (ReviewStates.assetId eq asset) and (ReviewStates.actorId eq to) }
                            .singleOrNull()
                    if (other != null && other[ReviewStates.updatedAt] >= at) {
                        ReviewStates.deleteWhere { (ReviewStates.assetId eq asset) and (ReviewStates.actorId eq from) }
                        continue
                    }
                    if (other != null) {
                        ReviewStates.deleteWhere { (ReviewStates.assetId eq asset) and (ReviewStates.actorId eq to) }
                    }
                    ReviewStates.update({ (ReviewStates.assetId eq asset) and (ReviewStates.actorId eq from) }) {
                        it[ReviewStates.actorId] = to
                    }
                }
                mine.map { it.first }
            }
        assets.forEach { refresh(AssetId(it)) }
        return assets.size
    }

    private fun refresh(assetId: AssetId) {
        synchronized(refreshLock) {
            transaction(db) {
                val rows =
                    ReviewStates
                        .selectAll()
                        .where { ReviewStates.assetId eq assetId.value }
                        .map { it[ReviewStates.actorId] to it.toRecord() }
                if (rows.isEmpty()) {
                    ReviewSummaries.deleteWhere { ReviewSummaries.assetId eq assetId.value }
                    return@transaction
                }
                val team = rows.firstOrNull { it.first == TEAM_ACTOR }?.second?.toPick()
                val clients = rows.filter { it.first != TEAM_ACTOR }.map { it.second.toPick() }
                val r = ReviewRollup.of(team, clients)
                ReviewSummaries.upsert {
                    it[ReviewSummaries.assetId] = assetId.value
                    it[stars] = r.stars
                    it[ratedBy] = r.ratedBy
                    it[starsSum] = r.starsSum
                    it[averageX100] = Math.round(r.starsAverage * HUNDRED).toInt()
                    it[labels] = LabelBits.encode(r.labels)
                    it[flag] = r.flag?.name?.lowercase()
                    it[likes] = r.likes
                    it[updatedAt] = (r.updatedAt ?: Instant.EPOCH).toEpochMilli()
                    it[updatedBy] = r.updatedBy.orEmpty().take(MAX_ACTOR)
                }
            }
        }
    }

    private fun ReviewRecord.toPick() = Pick(state, updatedAt ?: Instant.EPOCH, updatedBy.orEmpty())

    private fun insertFirst(
        actor: String,
        record: ReviewRecord,
    ): Boolean =
        try {
            transaction(db) {
                ReviewStates.insert {
                    it[assetId] = record.assetId.value
                    it[actorId] = actor
                    it.fill(record)
                }
            }
            true
        } catch (
            @Suppress("TooGenericExceptionCaught") e: Exception,
        ) {
            // The primary key refuses a second first write. Anything else is a real failure.
            if (find(record.assetId, actor) == null) throw e
            false
        }

    private fun updateIfCurrent(
        actor: String,
        record: ReviewRecord,
        expectedVersion: Long,
    ): Boolean =
        transaction(db) {
            ReviewStates.update({
                (ReviewStates.assetId eq record.assetId.value) and
                    (ReviewStates.actorId eq actor) and
                    (ReviewStates.version eq expectedVersion)
            }) { it.fill(record) } == 1
        }

    override fun changedSince(
        shootId: ShootId,
        sinceMs: Long?,
        filter: ReviewPullFilter,
    ): List<ReviewDeltaRow> =
        transaction(db) {
            var where: Op<Boolean> = Assets.shootId eq shootId.value
            sinceMs?.let { where = where and (ReviewSummaries.updatedAt greaterEq it) }
            filter.minStars?.let { where = where and (ReviewSummaries.stars greaterEq it) }
            filter.labels?.takeIf { it.isNotEmpty() }?.let {
                where = where and ((ReviewSummaries.labels bitwiseAnd LabelBits.encode(it)) neq 0)
            }
            filter.flag?.let { where = where and (ReviewSummaries.flag eq it.name.lowercase()) }
            ReviewSummaries
                .join(Assets, JoinType.INNER, ReviewSummaries.assetId, Assets.id)
                .join(ReviewStates, JoinType.LEFT, ReviewSummaries.assetId, ReviewStates.assetId) {
                    ReviewStates.actorId eq TEAM_ACTOR
                }.selectAll()
                .where { where }
                .orderBy(ReviewSummaries.updatedAt to SortOrder.ASC, ReviewSummaries.assetId to SortOrder.ASC)
                .map { row ->
                    val state =
                        ReviewState(
                            Stars(row[ReviewSummaries.stars]),
                            LabelBits.decode(row[ReviewSummaries.labels]),
                            row[ReviewSummaries.flag]?.let { Flag.valueOf(it.uppercase()) },
                            row[ReviewSummaries.likes] > 0,
                            row.getOrNull(ReviewStates.version) ?: 0L,
                        )
                    val record =
                        ReviewRecord(
                            AssetId(row[ReviewSummaries.assetId]),
                            state,
                            Instant.ofEpochMilli(row[ReviewSummaries.updatedAt]),
                            row[ReviewSummaries.updatedBy],
                        )
                    ReviewDeltaRow(record, row[Assets.filename], row[Assets.sha256])
                }
        }

    override fun rollups(assetIds: Collection<AssetId>): Map<AssetId, ReviewRollup> {
        if (assetIds.isEmpty()) return emptyMap()
        return transaction(db) {
            ReviewSummaries
                .selectAll()
                .where { ReviewSummaries.assetId inList assetIds.map { it.value } }
                .associate { row ->
                    AssetId(row[ReviewSummaries.assetId]) to
                        ReviewRollup(
                            row[ReviewSummaries.stars],
                            row[ReviewSummaries.averageX100] / HUNDRED,
                            row[ReviewSummaries.ratedBy],
                            row[ReviewSummaries.starsSum],
                            LabelBits.decode(row[ReviewSummaries.labels]),
                            row[ReviewSummaries.flag]?.let { Flag.valueOf(it.uppercase()) },
                            row[ReviewSummaries.likes],
                            Instant.ofEpochMilli(row[ReviewSummaries.updatedAt]),
                            row[ReviewSummaries.updatedBy],
                        )
                }
        }
    }

    override fun picks(assetId: AssetId): List<ReviewPick> =
        transaction(db) {
            ReviewStates
                .selectAll()
                .where { ReviewStates.assetId eq assetId.value }
                .orderBy(ReviewStates.updatedAt to SortOrder.DESC, ReviewStates.actorId to SortOrder.ASC)
                .map { ReviewPick(it[ReviewStates.actorId], it.toRecord()) }
        }

    override fun rebuildMissingSummaries(): Int {
        val missing =
            transaction(db) {
                val have = ReviewSummaries.select(ReviewSummaries.assetId)
                ReviewStates
                    .select(ReviewStates.assetId)
                    .withDistinct()
                    .where { ReviewStates.assetId notInSubQuery have }
                    .map { AssetId(it[ReviewStates.assetId]) }
            }
        missing.forEach(::refresh)
        return missing.size
    }

    private fun org.jetbrains.exposed.v1.core.statements.UpdateBuilder<*>.fill(record: ReviewRecord) {
        this[ReviewStates.stars] = record.state.stars.value
        this[ReviewStates.labels] = LabelBits.encode(record.state.labels)
        this[ReviewStates.flag] =
            record.state.flag
                ?.name
                ?.lowercase()
        this[ReviewStates.liked] = record.state.liked
        this[ReviewStates.version] = record.state.version
        this[ReviewStates.updatedAt] = (record.updatedAt ?: Instant.EPOCH).toEpochMilli()
        this[ReviewStates.updatedBy] = record.updatedBy.orEmpty().take(MAX_ACTOR)
    }

    private fun org.jetbrains.exposed.v1.core.ResultRow.toRecord() =
        ReviewRecord(
            assetId = AssetId(this[ReviewStates.assetId]),
            state =
                ReviewState(
                    stars = Stars(this[ReviewStates.stars]),
                    labels = LabelBits.decode(this[ReviewStates.labels]),
                    flag = this[ReviewStates.flag]?.let { Flag.valueOf(it.uppercase()) },
                    liked = this[ReviewStates.liked],
                    version = this[ReviewStates.version],
                ),
            updatedAt = Instant.ofEpochMilli(this[ReviewStates.updatedAt]),
            updatedBy = this[ReviewStates.updatedBy],
        )

    private companion object {
        const val MAX_ACTOR = 100
        const val HUNDRED = 100.0
    }
}
