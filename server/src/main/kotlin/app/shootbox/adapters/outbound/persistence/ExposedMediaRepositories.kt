// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.persistence

import app.shootbox.application.Job
import app.shootbox.application.JobQueue
import app.shootbox.application.Rendition
import app.shootbox.application.RenditionKind
import app.shootbox.application.RenditionRepository
import app.shootbox.domain.AssetId
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.lessEq
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import java.time.Instant
import java.util.UUID

class ExposedRenditionRepository(
    private val db: Database,
) : RenditionRepository {
    override fun replace(
        assetId: AssetId,
        revision: Int,
        renditions: List<Rendition>,
        at: Instant,
    ) {
        transaction(db) {
            Renditions.deleteWhere { (Renditions.assetId eq assetId.value) and (Renditions.revision eq revision) }
            renditions.forEach { r ->
                Renditions.insert {
                    it[Renditions.assetId] = assetId.value
                    it[Renditions.revision] = revision
                    it[kind] = r.kind.wire
                    it[storageKey] = r.key
                    it[width] = r.width
                    it[height] = r.height
                    it[mimeType] = r.mimeType
                    it[size] = r.size
                    it[colorProfile] = r.colorProfile
                    it[createdAt] = at.toEpochMilli()
                }
            }
        }
    }

    override fun list(
        assetId: AssetId,
        revision: Int,
    ): List<Rendition> =
        transaction(db) {
            Renditions
                .selectAll()
                .where { (Renditions.assetId eq assetId.value) and (Renditions.revision eq revision) }
                .orderBy(Renditions.kind)
                .map { it.toRendition() }
        }

    override fun find(
        assetId: AssetId,
        revision: Int,
        kind: RenditionKind,
    ): Rendition? =
        transaction(db) {
            Renditions
                .selectAll()
                .where {
                    (Renditions.assetId eq assetId.value) and (Renditions.revision eq revision) and
                        (Renditions.kind eq kind.wire)
                }.singleOrNull()
                ?.toRendition()
        }

    private fun org.jetbrains.exposed.v1.core.ResultRow.toRendition() =
        Rendition(
            assetId = AssetId(this[Renditions.assetId]),
            revision = this[Renditions.revision],
            kind = RenditionKind.fromWire(this[Renditions.kind]) ?: error("unknown rendition kind"),
            key = this[Renditions.storageKey],
            width = this[Renditions.width],
            height = this[Renditions.height],
            mimeType = this[Renditions.mimeType],
            size = this[Renditions.size],
            colorProfile = this[Renditions.colorProfile],
        )
}

/**
 * A durable queue in the database. Claiming is an optimistic update (`queued` to `running` only if still queued), so it
 * works the same on every supported database without row locks.
 */
class ExposedJobQueue(
    private val db: Database,
) : JobQueue {
    override fun enqueue(
        assetId: AssetId,
        at: Instant,
        revision: Int,
    ) {
        transaction(db) {
            Jobs.insert {
                it[id] = UUID.randomUUID().toString()
                it[Jobs.revision] = revision
                it[type] = TYPE
                it[Jobs.assetId] = assetId.value
                it[state] = QUEUED
                it[attempts] = 0
                it[runAfter] = at.toEpochMilli()
                it[createdAt] = at.toEpochMilli()
                it[updatedAt] = at.toEpochMilli()
            }
        }
    }

    override fun claimNext(now: Instant): Job? =
        transaction(db) {
            val candidates =
                Jobs
                    .selectAll()
                    .where { (Jobs.state eq QUEUED) and (Jobs.runAfter lessEq now.toEpochMilli()) }
                    .orderBy(Jobs.runAfter to SortOrder.ASC, Jobs.id to SortOrder.ASC)
                    .limit(CANDIDATES)
                    .toList()
            for (row in candidates) {
                val claimed =
                    Jobs.update({ (Jobs.id eq row[Jobs.id]) and (Jobs.state eq QUEUED) }) {
                        it[state] = RUNNING
                        it[updatedAt] = now.toEpochMilli()
                    }
                if (claimed ==
                    1
                ) {
                    return@transaction Job(
                        row[Jobs.id],
                        AssetId(row[Jobs.assetId]),
                        row[Jobs.attempts],
                        row[Jobs.revision],
                    )
                }
            }
            null
        }

    override fun complete(
        id: String,
        at: Instant,
    ) {
        transaction(db) {
            Jobs.update({ Jobs.id eq id }) {
                it[state] = DONE
                it[updatedAt] = at.toEpochMilli()
            }
        }
    }

    override fun retry(
        id: String,
        error: String,
        runAfter: Instant,
        at: Instant,
    ) {
        transaction(db) {
            val current =
                Jobs
                    .selectAll()
                    .where { Jobs.id eq id }
                    .singleOrNull()
                    ?.get(Jobs.attempts) ?: 0
            Jobs.update({ Jobs.id eq id }) {
                it[state] = QUEUED
                it[attempts] = current + 1
                it[lastError] = error
                it[Jobs.runAfter] = runAfter.toEpochMilli()
                it[updatedAt] = at.toEpochMilli()
            }
        }
    }

    override fun fail(
        id: String,
        error: String,
        at: Instant,
    ) {
        transaction(db) {
            Jobs.update({ Jobs.id eq id }) {
                it[state] = FAILED
                it[lastError] = error
                it[updatedAt] = at.toEpochMilli()
            }
        }
    }

    override fun recoverRunning(at: Instant): Int =
        transaction(db) {
            Jobs.update({ Jobs.state eq RUNNING }) {
                it[state] = QUEUED
                it[updatedAt] = at.toEpochMilli()
            }
        }

    private companion object {
        const val TYPE = "process_asset"
        const val QUEUED = "queued"
        const val RUNNING = "running"
        const val DONE = "done"
        const val FAILED = "failed"
        const val CANDIDATES = 5
    }
}
