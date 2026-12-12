// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.persistence

import app.shootbox.application.ActivityQuery
import app.shootbox.application.ActivityRepository
import app.shootbox.application.ActivityRow
import app.shootbox.application.ActorKind
import app.shootbox.domain.AssetId
import app.shootbox.domain.OrgId
import app.shootbox.domain.ShootId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greater
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.isNotNull
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.core.less
import org.jetbrains.exposed.v1.core.neq
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.upsert
import java.time.Instant

class ExposedActivityRepository(
    private val db: Database,
) : ActivityRepository {
    private fun whereOf(query: ActivityQuery): Op<Boolean> {
        var where: Op<Boolean> = (AuditLogs.orgId eq query.orgId.value) and (AuditLogs.action inList query.actions)
        query.shootIds?.let { ids -> where = where and (AuditLogs.shootId inList ids.map { it.value }) }
        query.kinds?.let { kinds ->
            where = where and (AuditLogs.actorKind inList kinds.map { it.name.lowercase() })
        }
        query.actorId?.let { where = where and (AuditLogs.actorId eq it) }
        query.exceptActorId?.let { where = where and ((AuditLogs.actorId neq it) or AuditLogs.actorId.isNull()) }
        query.since?.let { where = where and (AuditLogs.at greater it.toEpochMilli()) }
        query.after?.let {
            val ms = it.at.toEpochMilli()
            where = where and ((AuditLogs.at less ms) or ((AuditLogs.at eq ms) and (AuditLogs.id less it.id)))
        }
        return where
    }

    override fun shootsWith(query: ActivityQuery): Set<ShootId> =
        transaction(db) {
            val where = whereOf(query)
            AuditLogs
                .select(AuditLogs.shootId)
                .withDistinct()
                .where { where and AuditLogs.shootId.isNotNull() }
                .mapNotNull { it[AuditLogs.shootId]?.let(::ShootId) }
                .toSet()
        }

    override fun events(query: ActivityQuery): List<ActivityRow> =
        transaction(db) {
            val where = whereOf(query)
            AuditLogs
                .join(Shoots, JoinType.LEFT, AuditLogs.shootId, Shoots.id)
                .selectAll()
                .where { where }
                .orderBy(AuditLogs.at to SortOrder.DESC, AuditLogs.id to SortOrder.DESC)
                .limit(query.limit)
                .map { it.toRow() }
        }

    override fun find(
        orgId: OrgId,
        id: String,
    ): ActivityRow? =
        transaction(db) {
            AuditLogs
                .join(Shoots, JoinType.LEFT, AuditLogs.shootId, Shoots.id)
                .selectAll()
                .where { (AuditLogs.orgId eq orgId.value) and (AuditLogs.id eq id) }
                .singleOrNull()
                ?.toRow()
        }

    override fun readAt(readerId: String): Instant? =
        transaction(db) {
            ActivityReads
                .selectAll()
                .where { ActivityReads.readerId eq readerId }
                .singleOrNull()
                ?.get(ActivityReads.readAt)
                ?.let(Instant::ofEpochMilli)
        }

    override fun markRead(
        readerId: String,
        at: Instant,
    ) {
        transaction(db) {
            ActivityReads.upsert {
                it[ActivityReads.readerId] = readerId
                it[readAt] = at.toEpochMilli()
            }
        }
    }

    private fun ResultRow.toRow() =
        ActivityRow(
            id = this[AuditLogs.id],
            shootId = this[AuditLogs.shootId]?.let(::ShootId),
            shootName = this.getOrNull(Shoots.name),
            assetId = this[AuditLogs.assetId]?.let(::AssetId),
            actor = this[AuditLogs.actor],
            actorId = this[AuditLogs.actorId],
            actorKind = this[AuditLogs.actorKind]?.let { ActorKind.valueOf(it.uppercase()) } ?: ActorKind.SYSTEM,
            action = this[AuditLogs.action],
            data =
                Json
                    .parseToJsonElement(
                        this[AuditLogs.data],
                    ).jsonObject
                    .mapValues { it.value.jsonPrimitive.content },
            at = Instant.ofEpochMilli(this[AuditLogs.at]),
        )
}
