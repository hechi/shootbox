// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.persistence

import app.shootbox.application.ShootCounts
import app.shootbox.application.ShootStats
import app.shootbox.domain.AssetState
import app.shootbox.domain.ShootMode
import app.shootbox.domain.ShootStatus
import org.jetbrains.exposed.v1.core.Case
import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.count
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greater
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.inSubQuery
import org.jetbrains.exposed.v1.core.intLiteral
import org.jetbrains.exposed.v1.core.isNotNull
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.core.neq
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.core.sum
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll

private const val YES = "yes"
private val DOWNLOADED = listOf("asset.downloaded", "shoot.downloaded")

/** Shoots with a comment of a client that nobody has resolved yet. */
internal fun shootsNeedingReview() =
    Comments
        .join(Assets, JoinType.INNER, Comments.assetId, Assets.id)
        .select(Assets.shootId)
        .where { (Comments.resolved eq false) and (Comments.authorIsClient eq true) }

/** The numbers on the cards of the given shoots. Call it inside a transaction. */
internal fun shootStats(
    shootIds: List<String>,
    nowMs: Long,
): Map<String, ShootStats> {
    if (shootIds.isEmpty()) return emptyMap()
    val likes = ReviewSummaries.likes.sum()
    val selected = Case().When(ReviewSummaries.flag eq YES, intLiteral(1)).Else(intLiteral(0)).sum()
    val marks =
        ReviewSummaries
            .join(Assets, JoinType.INNER, ReviewSummaries.assetId, Assets.id)
            .select(Assets.shootId, likes, selected)
            .where { Assets.shootId inList shootIds }
            .groupBy(Assets.shootId)
            .associate { it[Assets.shootId] to ((it[likes] ?: 0) to (it[selected] ?: 0)) }
    val commentCount = Comments.id.count()
    val comments =
        Comments
            .join(Assets, JoinType.INNER, Comments.assetId, Assets.id)
            .select(Assets.shootId, commentCount)
            .where { Assets.shootId inList shootIds }
            .groupBy(Assets.shootId)
            .associate { it[Assets.shootId] to it[commentCount] }
    val downloadCount = AuditLogs.id.count()
    val downloads =
        AuditLogs
            .select(AuditLogs.shootId, downloadCount)
            .where { (AuditLogs.shootId inList shootIds) and (AuditLogs.action inList DOWNLOADED) }
            .groupBy(AuditLogs.shootId)
            .associate { it[AuditLogs.shootId] to it[downloadCount] }
    val states = fileStates(shootIds)
    val protected = passwordProtected(shootIds, nowMs)
    return shootIds.associateWith { id ->
        ShootStats(
            likes = marks[id]?.first?.toLong() ?: 0,
            selected = marks[id]?.second?.toLong() ?: 0,
            comments = comments[id] ?: 0,
            downloads = downloads[id] ?: 0,
            uploadProgress = states[id],
            passwordProtected = id in protected,
        )
    }
}

/** The shoots that have a share link with a password that works now: not revoked and not expired. */
private fun passwordProtected(
    shootIds: List<String>,
    nowMs: Long,
): Set<String> =
    ShareLinks
        .select(ShareLinks.shootId)
        .withDistinct()
        .where {
            (ShareLinks.shootId inList shootIds) and ShareLinks.revokedAt.isNull() and
                ShareLinks.passwordHash.isNotNull() and
                (ShareLinks.expiresAt.isNull() or (ShareLinks.expiresAt greater nowMs))
        }.map { it[ShareLinks.shootId] }
        .toSet()

/** Per shoot, the share of its files that are ready, for shoots that still have files on their way. */
private fun fileStates(shootIds: List<String>): Map<String, Double> {
    val n = Assets.id.count()
    val perState =
        Assets
            .select(Assets.shootId, Assets.state, n)
            .where { Assets.shootId inList shootIds }
            .groupBy(Assets.shootId, Assets.state)
            .map { Triple(it[Assets.shootId], it[Assets.state], it[n]) }
    return perState
        .groupBy({ it.first }, { it.second to it.third })
        .mapNotNull { (id, states) ->
            val byState = states.toMap()
            val ready = byState[AssetState.READY.name.lowercase()] ?: 0
            val onTheWay =
                (byState[AssetState.UPLOADING.name.lowercase()] ?: 0) +
                    (byState[AssetState.PROCESSING.name.lowercase()] ?: 0)
            // files that failed are not waited for
            if (onTheWay == 0L) null else id to ready.toDouble() / (ready + onTheWay)
        }.toMap()
}

internal fun shootCounts(
    orgId: String,
    ids: Set<String>?,
): ShootCounts {
    val live: Op<Boolean> =
        (Shoots.orgId eq orgId) and (Shoots.status neq ShootStatus.ARCHIVED.name.lowercase()) and
            (ids?.let { Shoots.id inList it } ?: Op.TRUE)

    fun count(extra: Op<Boolean>) =
        Shoots
            .selectAll()
            .where { live and extra }
            .count()
            .toInt()
    return ShootCounts(
        all = count(Op.TRUE),
        collaboration = count(Shoots.mode eq ShootMode.COLLABORATION.name.lowercase()),
        presentation = count(Shoots.mode eq ShootMode.PRESENTATION.name.lowercase()),
        needsReview = count(Shoots.id inSubQuery shootsNeedingReview()),
    )
}
