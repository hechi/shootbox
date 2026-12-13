// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.persistence

import app.shootbox.application.Finished
import app.shootbox.application.InboxComment
import app.shootbox.application.InboxRepository
import app.shootbox.application.InboxSelection
import app.shootbox.domain.AssetId
import app.shootbox.domain.OrgId
import app.shootbox.domain.ShootId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.count
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.upsert
import java.time.Instant

private const val SELECTION_SENT = "selection.sent"

class ExposedInboxRepository(
    private val db: Database,
) : InboxRepository {
    private fun openComments(
        orgId: OrgId,
        shootIds: Set<ShootId>?,
    ): Op<Boolean> {
        var where: Op<Boolean> =
            (Shoots.orgId eq orgId.value) and (Comments.resolved eq false) and (Comments.authorIsClient eq true)
        shootIds?.let { ids -> where = where and (Assets.shootId inList ids.map { it.value }) }
        return where
    }

    private fun commentJoin() =
        Comments
            .join(Assets, JoinType.INNER, Comments.assetId, Assets.id)
            .join(Shoots, JoinType.INNER, Assets.shootId, Shoots.id)

    override fun openComments(
        orgId: OrgId,
        shootIds: Set<ShootId>?,
        limit: Int,
    ): List<InboxComment> =
        transaction(db) {
            val where = openComments(orgId, shootIds)
            commentJoin()
                .selectAll()
                .where { where }
                .orderBy(Comments.createdAt to SortOrder.DESC, Comments.id to SortOrder.DESC)
                .limit(limit)
                .map {
                    InboxComment(
                        it[Comments.id],
                        AssetId(it[Comments.assetId]),
                        it[Assets.filename],
                        ShootId(it[Shoots.id]),
                        it[Shoots.name],
                        it[Comments.authorName],
                        it[Comments.body],
                        Instant.ofEpochMilli(it[Comments.createdAt]),
                    )
                }
        }

    override fun countOpenComments(
        orgId: OrgId,
        shootIds: Set<ShootId>?,
    ): Int =
        transaction(db) {
            val where = openComments(orgId, shootIds)
            val n = Comments.id.count()
            commentJoin()
                .select(n)
                .where { where }
                .single()[n]
                .toInt()
        }

    private fun openSelections(
        orgId: OrgId,
        shootIds: Set<ShootId>?,
    ): Op<Boolean> {
        var where: Op<Boolean> =
            (AuditLogs.orgId eq orgId.value) and (AuditLogs.action eq SELECTION_SENT) and InboxDone.entryId.isNull()
        shootIds?.let { ids -> where = where and (AuditLogs.shootId inList ids.map { it.value }) }
        return where
    }

    private fun selectionJoin() =
        AuditLogs
            .join(Shoots, JoinType.INNER, AuditLogs.shootId, Shoots.id)
            .join(InboxDone, JoinType.LEFT, AuditLogs.id, InboxDone.entryId)

    override fun openSelections(
        orgId: OrgId,
        shootIds: Set<ShootId>?,
        limit: Int,
    ): List<InboxSelection> =
        transaction(db) {
            val where = openSelections(orgId, shootIds)
            selectionJoin()
                .selectAll()
                .where { where }
                .orderBy(AuditLogs.at to SortOrder.DESC, AuditLogs.id to SortOrder.DESC)
                .limit(limit)
                .map {
                    val files =
                        runCatching {
                            Json
                                .parseToJsonElement(
                                    it[AuditLogs.data],
                                ).jsonObject["files"]
                                ?.jsonPrimitive
                                ?.content
                        }.getOrNull()
                    InboxSelection(
                        it[AuditLogs.id],
                        ShootId(it[Shoots.id]),
                        it[Shoots.name],
                        it[AuditLogs.actor],
                        it[AuditLogs.actorId],
                        files?.toIntOrNull() ?: 0,
                        Instant.ofEpochMilli(it[AuditLogs.at]),
                    )
                }
        }

    override fun countOpenSelections(
        orgId: OrgId,
        shootIds: Set<ShootId>?,
    ): Int =
        transaction(db) {
            val where = openSelections(orgId, shootIds)
            val n = AuditLogs.id.count()
            selectionJoin()
                .select(n)
                .where { where }
                .single()[n]
                .toInt()
        }

    override fun finish(
        orgId: OrgId,
        shootIds: Set<ShootId>?,
        entryId: String,
        userId: String,
        at: Instant,
    ): Finished =
        transaction(db) {
            var where: Op<Boolean> =
                (AuditLogs.id eq entryId) and (AuditLogs.orgId eq orgId.value) and (AuditLogs.action eq SELECTION_SENT)
            shootIds?.let { ids -> where = where and (AuditLogs.shootId inList ids.map { it.value }) }
            when {
                AuditLogs.select(AuditLogs.id).where { where }.none() -> Finished.NOT_FOUND
                InboxDone.select(InboxDone.entryId).where { InboxDone.entryId eq entryId }.any() -> Finished.ALREADY
                else -> {
                    InboxDone.upsert {
                        it[InboxDone.entryId] = entryId
                        it[InboxDone.orgId] = orgId.value
                        it[doneBy] = userId
                        it[doneAt] = at.toEpochMilli()
                    }
                    Finished.DONE
                }
            }
        }
}
