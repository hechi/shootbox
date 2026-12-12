// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.persistence

import app.shootbox.application.RevisionRepository
import app.shootbox.domain.AssetId
import app.shootbox.domain.Revision
import app.shootbox.domain.RevisionState
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import java.time.Instant

class ExposedRevisionRepository(
    private val db: Database,
) : RevisionRepository {
    override fun create(revision: Revision): Boolean =
        try {
            transaction(db) {
                Revisions.insert {
                    it[assetId] = revision.assetId.value
                    it[Revisions.revision] = revision.number
                    it.fill(revision)
                }
            }
            true
        } catch (
            @Suppress("TooGenericExceptionCaught") e: Exception,
        ) {
            // The primary key refuses a second row for the same number. Anything else is a real failure.
            if (find(revision.assetId, revision.number) == null) throw e
            false
        }

    override fun find(
        assetId: AssetId,
        number: Int,
    ): Revision? =
        transaction(db) {
            Revisions
                .selectAll()
                .where { (Revisions.assetId eq assetId.value) and (Revisions.revision eq number) }
                .singleOrNull()
                ?.toRevision()
        }

    override fun listForAsset(assetId: AssetId): List<Revision> =
        transaction(db) {
            Revisions
                .selectAll()
                .where { Revisions.assetId eq assetId.value }
                .orderBy(Revisions.revision to SortOrder.ASC)
                .map { it.toRevision() }
        }

    override fun update(revision: Revision) {
        transaction(db) {
            Revisions.update(
                { (Revisions.assetId eq revision.assetId.value) and (Revisions.revision eq revision.number) },
            ) {
                it.fill(revision)
            }
        }
    }

    override fun delete(
        assetId: AssetId,
        number: Int,
    ) {
        transaction(db) {
            Revisions.deleteWhere { (Revisions.assetId eq assetId.value) and (Revisions.revision eq number) }
        }
    }

    override fun latestVisible(assetIds: Collection<AssetId>): Map<AssetId, Revision> {
        if (assetIds.isEmpty()) return emptyMap()
        return transaction(db) {
            Revisions
                .selectAll()
                .where {
                    (Revisions.assetId inList assetIds.map { it.value }) and
                        (Revisions.visibleToClient eq true) and
                        (Revisions.state eq READY)
                }.map { it.toRevision() }
                .groupBy { it.assetId }
                .mapValues { (_, all) -> all.maxBy { it.number } }
        }
    }

    private fun org.jetbrains.exposed.v1.core.statements.UpdateBuilder<*>.fill(r: Revision) {
        this[Revisions.label] = r.label
        this[Revisions.note] = r.note
        this[Revisions.filename] = r.filename
        this[Revisions.state] = r.state.name.lowercase()
        this[Revisions.approved] = r.approved
        this[Revisions.approvedAt] = r.approvedAt?.toEpochMilli()
        this[Revisions.approvedBy] = r.approvedBy
        this[Revisions.approvedById] = r.approvedById
        this[Revisions.createdBy] = r.createdBy
        this[Revisions.createdAt] = r.createdAt.toEpochMilli()
        this[Revisions.visibleToClient] = r.visibleToClient
        this[Revisions.notifyClient] = r.notifyClient
        this[Revisions.resolves] = JsonArray(r.resolvesCommentIds.map(::JsonPrimitive)).toString()
        this[Revisions.originalKey] = r.originalKey
        this[Revisions.mimeType] = r.mimeType
        this[Revisions.size] = r.size
        this[Revisions.sha256] = r.sha256
        this[Revisions.width] = r.width
        this[Revisions.height] = r.height
        this[Revisions.durationMs] = r.durationMs
        this[Revisions.colorProfile] = r.colorProfile
    }

    private fun ResultRow.toRevision() =
        Revision(
            assetId = AssetId(this[Revisions.assetId]),
            number = this[Revisions.revision],
            label = this[Revisions.label],
            note = this[Revisions.note],
            filename = this[Revisions.filename],
            state = RevisionState.valueOf(this[Revisions.state].uppercase()),
            approved = this[Revisions.approved],
            approvedAt = this[Revisions.approvedAt]?.let(Instant::ofEpochMilli),
            approvedBy = this[Revisions.approvedBy],
            approvedById = this[Revisions.approvedById],
            createdBy = this[Revisions.createdBy],
            createdAt = Instant.ofEpochMilli(this[Revisions.createdAt]),
            visibleToClient = this[Revisions.visibleToClient],
            notifyClient = this[Revisions.notifyClient],
            resolvesCommentIds =
                Json.parseToJsonElement(this[Revisions.resolves]).jsonArray.mapNotNull {
                    it.jsonPrimitive.contentOrNull
                },
            originalKey = this[Revisions.originalKey],
            mimeType = this[Revisions.mimeType],
            size = this[Revisions.size],
            sha256 = this[Revisions.sha256],
            width = this[Revisions.width],
            height = this[Revisions.height],
            durationMs = this[Revisions.durationMs],
            colorProfile = this[Revisions.colorProfile],
        )

    private companion object {
        const val READY = "ready"
    }
}
