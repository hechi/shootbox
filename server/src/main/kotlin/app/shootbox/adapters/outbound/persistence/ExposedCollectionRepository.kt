// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.persistence

import app.shootbox.application.CollectionItemRepository
import app.shootbox.application.CollectionPhoto
import app.shootbox.application.CollectionPhotoKey
import app.shootbox.application.CollectionRepository
import app.shootbox.application.CollectionSummary
import app.shootbox.application.PhotoCollection
import app.shootbox.application.ProofFile
import app.shootbox.domain.AssetId
import app.shootbox.domain.AssetKind
import app.shootbox.domain.OrgId
import app.shootbox.domain.ShootId
import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.count
import org.jetbrains.exposed.v1.core.countDistinct
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.inSubQuery
import org.jetbrains.exposed.v1.core.less
import org.jetbrains.exposed.v1.core.neq
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import java.time.Instant

private const val READY = "ready"
private const val COVERS = 4

private fun key(name: String) = name.lowercase()

private fun ResultRow.toCollection() =
    PhotoCollection(
        this[Collections.id],
        OrgId(this[Collections.orgId]),
        this[Collections.name],
        this[Collections.createdBy],
        Instant.ofEpochMilli(this[Collections.createdAt]),
        Instant.ofEpochMilli(this[Collections.updatedAt]),
    )

private fun touch(
    id: String,
    at: Instant,
) {
    Collections.update({ (Collections.id eq id) and (Collections.updatedAt less at.toEpochMilli()) }) {
        it[updatedAt] = at.toEpochMilli()
    }
}

private fun itemJoin() =
    CollectionItems
        .join(Assets, JoinType.INNER, CollectionItems.assetId, Assets.id)
        .join(Shoots, JoinType.INNER, Assets.shootId, Shoots.id)

class ExposedCollectionRepository(
    private val db: Database,
) : CollectionRepository {
    override fun create(collection: PhotoCollection) {
        transaction(db) {
            Collections.insert {
                it[id] = collection.id
                it[orgId] = collection.orgId.value
                it[name] = collection.name
                it[nameKey] = key(collection.name)
                it[createdBy] = collection.createdBy
                it[createdAt] = collection.createdAt.toEpochMilli()
                it[updatedAt] = collection.updatedAt.toEpochMilli()
            }
        }
    }

    override fun find(
        orgId: OrgId,
        id: String,
    ): PhotoCollection? =
        transaction(db) {
            Collections
                .selectAll()
                .where { (Collections.id eq id) and (Collections.orgId eq orgId.value) }
                .singleOrNull()
                ?.toCollection()
        }

    override fun nameTaken(
        orgId: OrgId,
        name: String,
        exceptId: String?,
    ): Boolean =
        transaction(db) {
            var where: Op<Boolean> = (Collections.orgId eq orgId.value) and (Collections.nameKey eq key(name))
            exceptId?.let { where = where and (Collections.id neq it) }
            Collections.select(Collections.id).where { where }.any()
        }

    override fun rename(collection: PhotoCollection) {
        transaction(db) {
            Collections.update({ Collections.id eq collection.id }) {
                it[name] = collection.name
                it[nameKey] = key(collection.name)
                it[updatedAt] = collection.updatedAt.toEpochMilli()
            }
        }
    }

    override fun delete(
        orgId: OrgId,
        id: String,
    ) {
        transaction(db) {
            val owned =
                Collections.select(Collections.id).where {
                    (Collections.id eq id) and
                        (Collections.orgId eq orgId.value)
                }
            CollectionItems.deleteWhere { collectionId inSubQuery owned }
            Collections.deleteWhere { (Collections.id eq id) and (Collections.orgId eq orgId.value) }
        }
    }

    override fun list(orgId: OrgId): List<CollectionSummary> =
        transaction(db) {
            Collections
                .selectAll()
                .where { Collections.orgId eq orgId.value }
                .orderBy(Collections.updatedAt to SortOrder.DESC, Collections.id to SortOrder.DESC)
                .map { summaryOf(it.toCollection()) }
        }

    override fun summary(
        orgId: OrgId,
        id: String,
    ): CollectionSummary? =
        transaction(db) {
            Collections
                .selectAll()
                .where { (Collections.id eq id) and (Collections.orgId eq orgId.value) }
                .singleOrNull()
                ?.let { summaryOf(it.toCollection()) }
        }

    private fun summaryOf(c: PhotoCollection): CollectionSummary {
        val photos = CollectionItems.assetId.count()
        val shoots = Assets.shootId.countDistinct()
        val totals =
            itemJoin().select(photos, shoots).where { CollectionItems.collectionId eq c.id }.single()
        val covers =
            itemJoin()
                .select(CollectionItems.assetId)
                .where { (CollectionItems.collectionId eq c.id) and (Assets.state eq READY) }
                .orderBy(CollectionItems.addedAt to SortOrder.DESC, CollectionItems.assetId to SortOrder.DESC)
                .limit(COVERS)
                .map { AssetId(it[CollectionItems.assetId]) }
        return CollectionSummary(c, totals[photos].toInt(), totals[shoots].toInt(), covers)
    }
}

class ExposedCollectionItemRepository(
    private val db: Database,
) : CollectionItemRepository {
    override fun photos(
        id: String,
        after: CollectionPhotoKey?,
        limit: Int,
    ): List<CollectionPhoto> =
        transaction(db) {
            var where: Op<Boolean> = CollectionItems.collectionId eq id
            after?.let {
                val ms = it.addedAt.toEpochMilli()
                where =
                    where and (
                        (CollectionItems.addedAt less ms) or
                            ((CollectionItems.addedAt eq ms) and (CollectionItems.assetId less it.assetId))
                    )
            }
            itemJoin()
                .selectAll()
                .where { where }
                .orderBy(CollectionItems.addedAt to SortOrder.DESC, CollectionItems.assetId to SortOrder.DESC)
                .limit(limit)
                .map {
                    CollectionPhoto(
                        AssetId(it[CollectionItems.assetId]),
                        it[Assets.filename],
                        AssetKind.valueOf(it[Assets.kind].uppercase()),
                        ShootId(it[Shoots.id]),
                        it[Shoots.name],
                        Instant.ofEpochMilli(it[CollectionItems.addedAt]),
                    )
                }
        }

    override fun existing(
        orgId: OrgId,
        assetIds: Collection<String>,
    ): Set<String> =
        transaction(db) {
            Assets
                .join(Shoots, JoinType.INNER, Assets.shootId, Shoots.id)
                .select(Assets.id)
                .where { (Shoots.orgId eq orgId.value) and (Assets.id inList assetIds) }
                .map { it[Assets.id] }
                .toSet()
        }

    override fun addPhotos(
        id: String,
        assetIds: Collection<String>,
        at: Instant,
    ): Int =
        transaction(db) {
            val have =
                CollectionItems
                    .select(CollectionItems.assetId)
                    .where { (CollectionItems.collectionId eq id) and (CollectionItems.assetId inList assetIds) }
                    .map { it[CollectionItems.assetId] }
                    .toSet()
            val fresh = assetIds.filter { it !in have }
            fresh.forEach { asset ->
                CollectionItems.insert {
                    it[collectionId] = id
                    it[assetId] = asset
                    it[addedAt] = at.toEpochMilli()
                }
            }
            if (fresh.isNotEmpty()) touch(id, at)
            fresh.size
        }

    override fun removePhoto(
        id: String,
        assetId: String,
        at: Instant,
    ): Boolean =
        transaction(db) {
            val gone =
                CollectionItems.deleteWhere {
                    (collectionId eq id) and (CollectionItems.assetId eq assetId)
                }
            if (gone > 0) touch(id, at)
            gone > 0
        }

    override fun containing(
        orgId: OrgId,
        assetId: String,
    ): List<PhotoCollection> =
        transaction(db) {
            CollectionItems
                .join(Collections, JoinType.INNER, CollectionItems.collectionId, Collections.id)
                .select(Collections.columns)
                .where { (CollectionItems.assetId eq assetId) and (Collections.orgId eq orgId.value) }
                .orderBy(Collections.nameKey to SortOrder.ASC)
                .map { it.toCollection() }
        }

    override fun proofFiles(id: String): List<ProofFile> =
        transaction(db) {
            CollectionItems
                .join(Assets, JoinType.INNER, CollectionItems.assetId, Assets.id)
                .join(
                    Renditions,
                    JoinType.INNER,
                    onColumn = Assets.id,
                    otherColumn = Renditions.assetId,
                    additionalConstraint = { Renditions.revision eq Assets.currentRevision },
                ).selectAll()
                .where {
                    (CollectionItems.collectionId eq id) and
                        (Assets.state eq READY) and
                        (
                            ((Assets.kind eq "photo") and (Renditions.kind eq "preview")) or
                                ((Assets.kind eq "video") and (Renditions.kind eq "video-720p"))
                        )
                }.orderBy(CollectionItems.addedAt to SortOrder.DESC, CollectionItems.assetId to SortOrder.DESC)
                .map {
                    ProofFile(
                        it[Assets.filename],
                        AssetKind.valueOf(it[Assets.kind].uppercase()),
                        it[Renditions.storageKey],
                    )
                }
        }
}
