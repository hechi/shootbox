// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.persistence

import app.shootbox.application.ClientFeedbackRepository
import app.shootbox.application.ClientMark
import app.shootbox.application.ClientMarks
import app.shootbox.application.ReviewClient
import app.shootbox.domain.AssetId
import app.shootbox.domain.ClientFeedback
import app.shootbox.domain.ColorLabel
import app.shootbox.domain.Flag
import app.shootbox.domain.ReviewState
import app.shootbox.domain.ShareRole
import app.shootbox.domain.ShootId
import app.shootbox.domain.Stars
import app.shootbox.domain.TEAM_ACTOR
import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greater
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.neq
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.time.Instant

/** The clients' marks as the photographer looks at them: summed up for a photo, counted for the filter panel. */
class ExposedClientFeedback(
    private val db: Database,
) : ClientFeedbackRepository {
    override fun clientFeedback(
        assetIds: Collection<AssetId>,
        actor: String?,
    ): Map<AssetId, ClientFeedback> {
        if (assetIds.isEmpty()) return emptyMap()
        return transaction(db) {
            var where: Op<Boolean> =
                (ReviewStates.assetId inList assetIds.map { it.value }) and (ReviewStates.actorId neq TEAM_ACTOR)
            actor?.let { where = where and (ReviewStates.actorId eq it) }
            ReviewStates
                .selectAll()
                .where { where }
                .map { AssetId(it[ReviewStates.assetId]) to it.toState() }
                .groupBy({ it.first }, { it.second })
                .mapValues { ClientFeedback.of(it.value) }
        }
    }

    override fun clientsOf(
        shootId: ShootId,
        now: Instant,
    ): List<ReviewClient> =
        transaction(db) {
            ShareSessions
                .join(ShareLinks, JoinType.INNER, ShareSessions.shareId, ShareLinks.id)
                .select(ShareSessions.id, ShareSessions.userId, ShareSessions.displayName)
                .where {
                    (ShareLinks.shootId eq shootId.value) and
                        (ShareLinks.role eq ShareRole.CLIENT.name.lowercase()) and
                        (ShareSessions.expiresAt greater now.toEpochMilli())
                }.orderBy(ShareSessions.createdAt to SortOrder.ASC, ShareSessions.id to SortOrder.ASC)
                .map { ReviewClient(it[ShareSessions.userId] ?: it[ShareSessions.id], it[ShareSessions.displayName]) }
                .distinctBy { it.id }
        }

    override fun clientMarks(shootId: ShootId): ClientMarks =
        transaction(db) {
            val rows =
                ReviewStates
                    .join(Assets, JoinType.INNER, ReviewStates.assetId, Assets.id)
                    .select(ReviewStates.columns)
                    .where { (Assets.shootId eq shootId.value) and (ReviewStates.actorId neq TEAM_ACTOR) }
                    .filter {
                        it[ReviewStates.stars] > 0 ||
                            it[ReviewStates.label] != null ||
                            it[ReviewStates.flag] != null ||
                            it[ReviewStates.liked]
                    }
            ClientMarks(
                files = rows.map { it[ReviewStates.assetId] }.distinct().size,
                clients =
                    rows
                        .groupBy { it[ReviewStates.actorId] }
                        .map { (id, list) ->
                            val newest = list.maxBy { it[ReviewStates.updatedAt] }
                            ClientMark(id, newest[ReviewStates.updatedBy], list.size)
                        }.sortedWith(compareByDescending<ClientMark> { it.files }.thenBy { it.name }),
            )
        }

    private fun org.jetbrains.exposed.v1.core.ResultRow.toState() =
        ReviewState(
            Stars(this[ReviewStates.stars]),
            this[ReviewStates.label]?.let { ColorLabel.valueOf(it.uppercase()) },
            this[ReviewStates.flag]?.let { Flag.valueOf(it.uppercase()) },
            this[ReviewStates.liked],
            this[ReviewStates.version],
        )
}
