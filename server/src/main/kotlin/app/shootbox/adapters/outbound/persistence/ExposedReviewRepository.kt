// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.persistence

import app.shootbox.application.ReviewDeltaRow
import app.shootbox.application.ReviewPullFilter
import app.shootbox.application.ReviewRecord
import app.shootbox.application.ReviewRepository
import app.shootbox.domain.AssetId
import app.shootbox.domain.ColorLabel
import app.shootbox.domain.Flag
import app.shootbox.domain.ReviewState
import app.shootbox.domain.ShootId
import app.shootbox.domain.Stars
import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greaterEq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import java.time.Instant

class ExposedReviewRepository(
    private val db: Database,
) : ReviewRepository {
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
    ): Boolean =
        if (expectedVersion == 0L) insertFirst(actor, record) else updateIfCurrent(actor, record, expectedVersion)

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
        actor: String,
        sinceMs: Long?,
        filter: ReviewPullFilter,
    ): List<ReviewDeltaRow> =
        transaction(db) {
            var where: Op<Boolean> = (Assets.shootId eq shootId.value) and (ReviewStates.actorId eq actor)
            sinceMs?.let { where = where and (ReviewStates.updatedAt greaterEq it) }
            filter.minStars?.let { where = where and (ReviewStates.stars greaterEq it) }
            filter.label?.let { where = where and (ReviewStates.label eq it.name.lowercase()) }
            filter.flag?.let { where = where and (ReviewStates.flag eq it.name.lowercase()) }
            ReviewStates
                .join(Assets, JoinType.INNER, ReviewStates.assetId, Assets.id)
                .selectAll()
                .where { where }
                .orderBy(
                    ReviewStates.updatedAt to org.jetbrains.exposed.v1.core.SortOrder.ASC,
                    ReviewStates.assetId to org.jetbrains.exposed.v1.core.SortOrder.ASC,
                ).map { ReviewDeltaRow(it.toRecord(), it[Assets.filename], it[Assets.sha256]) }
        }

    private fun org.jetbrains.exposed.v1.core.statements.UpdateBuilder<*>.fill(record: ReviewRecord) {
        this[ReviewStates.stars] = record.state.stars.value
        this[ReviewStates.label] =
            record.state.label
                ?.name
                ?.lowercase()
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
                    label = this[ReviewStates.label]?.let { ColorLabel.valueOf(it.uppercase()) },
                    flag = this[ReviewStates.flag]?.let { Flag.valueOf(it.uppercase()) },
                    liked = this[ReviewStates.liked],
                    version = this[ReviewStates.version],
                ),
            updatedAt = Instant.ofEpochMilli(this[ReviewStates.updatedAt]),
            updatedBy = this[ReviewStates.updatedBy],
        )

    private companion object {
        const val MAX_ACTOR = 100
    }
}
