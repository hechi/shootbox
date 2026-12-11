// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.persistence

import app.shootbox.application.AssetFilter
import app.shootbox.application.AssetPage
import app.shootbox.application.AssetPageKey
import app.shootbox.application.AssetRepository
import app.shootbox.application.AssetSort
import app.shootbox.application.Upload
import app.shootbox.application.UploadPart
import app.shootbox.application.UploadRepository
import app.shootbox.application.UploadState
import app.shootbox.domain.Asset
import app.shootbox.domain.AssetId
import app.shootbox.domain.AssetKind
import app.shootbox.domain.AssetState
import app.shootbox.domain.OrgId
import app.shootbox.domain.ShootId
import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greater
import org.jetbrains.exposed.v1.core.less
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import java.time.Instant

private fun Long.toInstant(): Instant = Instant.ofEpochMilli(this)

class ExposedAssetRepository(
    private val db: Database,
) : AssetRepository {
    override fun create(asset: Asset) {
        transaction(db) {
            Assets.insert {
                it[id] = asset.id.value
                it[shootId] = asset.shootId.value
                it[kind] = asset.kind.name.lowercase()
                it[filename] = asset.filename
                it[state] = asset.state.name.lowercase()
                it[mimeType] = asset.mimeType
                it[size] = asset.size
                it[width] = asset.width
                it[height] = asset.height
                it[durationMs] = asset.durationMs
                it[colorProfile] = asset.colorProfile
                it[capturedAt] = asset.capturedAt?.toEpochMilli()
                it[currentRevision] = asset.currentRevision
                it[originalKey] = asset.originalKey
                it[sha256] = asset.sha256
                it[createdBy] = asset.createdBy
                it[createdAt] = asset.createdAt.toEpochMilli()
            }
        }
    }

    override fun find(
        shootId: ShootId,
        id: AssetId,
    ): Asset? =
        transaction(db) {
            Assets
                .selectAll()
                .where { (Assets.id eq id.value) and (Assets.shootId eq shootId.value) }
                .singleOrNull()
                ?.toAsset()
        }

    override fun findById(id: AssetId): Asset? =
        transaction(db) {
            Assets
                .selectAll()
                .where { Assets.id eq id.value }
                .singleOrNull()
                ?.toAsset()
        }

    override fun findForOrg(
        orgId: OrgId,
        id: AssetId,
    ): Asset? =
        transaction(db) {
            Assets
                .join(Shoots, JoinType.INNER, Assets.shootId, Shoots.id)
                .selectAll()
                .where { (Assets.id eq id.value) and (Shoots.orgId eq orgId.value) }
                .singleOrNull()
                ?.toAsset()
        }

    override fun list(
        shootId: ShootId,
        filter: AssetFilter,
        after: AssetPageKey?,
        limit: Int,
    ): AssetPage =
        transaction(db) {
            var where: Op<Boolean> = Assets.shootId eq shootId.value
            filter.kind?.let { where = where and (Assets.kind eq it.name.lowercase()) }
            val byName = filter.sort == AssetSort.NAME
            after?.let { k ->
                where = where and
                    if (byName) {
                        (Assets.filename greater k.sortValue) or
                            ((Assets.filename eq k.sortValue) and (Assets.id greater k.id))
                    } else {
                        val ms = k.sortValue.toLong()
                        (Assets.createdAt less ms) or ((Assets.createdAt eq ms) and (Assets.id less k.id))
                    }
            }
            val order = if (byName) SortOrder.ASC else SortOrder.DESC
            val rows =
                Assets
                    .selectAll()
                    .where { where }
                    .orderBy((if (byName) Assets.filename else Assets.createdAt) to order, Assets.id to order)
                    .limit(limit + 1)
                    .toList()
            val items = rows.take(limit).map { it.toAsset() }
            val next =
                if (rows.size > limit) {
                    items.last().let {
                        AssetPageKey(
                            if (byName) it.filename else it.createdAt.toEpochMilli().toString(),
                            it.id.value,
                        )
                    }
                } else {
                    null
                }
            AssetPage(items, next)
        }

    override fun update(asset: Asset) {
        transaction(db) {
            Assets.update({ Assets.id eq asset.id.value }) {
                it[kind] = asset.kind.name.lowercase()
                it[filename] = asset.filename
                it[state] = asset.state.name.lowercase()
                it[mimeType] = asset.mimeType
                it[size] = asset.size
                it[width] = asset.width
                it[height] = asset.height
                it[durationMs] = asset.durationMs
                it[colorProfile] = asset.colorProfile
                it[capturedAt] = asset.capturedAt?.toEpochMilli()
                it[currentRevision] = asset.currentRevision
                it[originalKey] = asset.originalKey
                it[sha256] = asset.sha256
            }
        }
    }

    override fun delete(id: AssetId) {
        transaction(db) {
            ReviewStates.deleteWhere { assetId eq id.value }
            Renditions.deleteWhere { assetId eq id.value }
            Jobs.deleteWhere { assetId eq id.value }
            val uploadIds = Uploads.selectAll().where { Uploads.assetId eq id.value }.map { it[Uploads.id] }
            uploadIds.forEach { u -> UploadParts.deleteWhere { uploadId eq u } }
            Uploads.deleteWhere { assetId eq id.value }
            Assets.deleteWhere { Assets.id eq id.value }
        }
    }

    private fun ResultRow.toAsset() =
        Asset(
            id = AssetId(this[Assets.id]),
            shootId = ShootId(this[Assets.shootId]),
            kind = AssetKind.valueOf(this[Assets.kind].uppercase()),
            filename = this[Assets.filename],
            state = AssetState.valueOf(this[Assets.state].uppercase()),
            mimeType = this[Assets.mimeType],
            size = this[Assets.size],
            width = this[Assets.width],
            height = this[Assets.height],
            durationMs = this[Assets.durationMs],
            colorProfile = this[Assets.colorProfile],
            capturedAt = this[Assets.capturedAt]?.toInstant(),
            currentRevision = this[Assets.currentRevision],
            originalKey = this[Assets.originalKey],
            sha256 = this[Assets.sha256],
            createdBy = this[Assets.createdBy],
            createdAt = this[Assets.createdAt].toInstant(),
        )
}

class ExposedUploadRepository(
    private val db: Database,
) : UploadRepository {
    override fun create(upload: Upload) {
        transaction(db) {
            Uploads.insert {
                it[id] = upload.id
                it[assetId] = upload.assetId.value
                it[shootId] = upload.shootId.value
                it[size] = upload.size
                it[partSize] = upload.partSize
                it[expectedSha256] = upload.expectedSha256
                it[state] = upload.state.name.lowercase()
                it[createdAt] = upload.createdAt.toEpochMilli()
            }
        }
    }

    override fun find(id: String): Upload? =
        transaction(db) {
            Uploads.selectAll().where { Uploads.id eq id }.singleOrNull()?.let {
                Upload(
                    id = it[Uploads.id],
                    assetId = AssetId(it[Uploads.assetId]),
                    shootId = ShootId(it[Uploads.shootId]),
                    size = it[Uploads.size],
                    partSize = it[Uploads.partSize],
                    expectedSha256 = it[Uploads.expectedSha256],
                    state = UploadState.valueOf(it[Uploads.state].uppercase()),
                    createdAt = it[Uploads.createdAt].toInstant(),
                )
            }
        }

    override fun setState(
        id: String,
        state: UploadState,
        at: Instant?,
    ) {
        transaction(db) {
            Uploads.update({ Uploads.id eq id }) {
                it[Uploads.state] = state.name.lowercase()
                it[completedAt] = at?.toEpochMilli()
            }
        }
    }

    override fun savePart(
        uploadId: String,
        part: UploadPart,
    ) {
        transaction(db) {
            UploadParts.deleteWhere { (UploadParts.uploadId eq uploadId) and (partNumber eq part.number) }
            UploadParts.insert {
                it[UploadParts.uploadId] = uploadId
                it[partNumber] = part.number
                it[size] = part.size
                it[sha256] = part.sha256
            }
        }
    }

    override fun parts(uploadId: String): List<UploadPart> =
        transaction(db) {
            UploadParts
                .selectAll()
                .where { UploadParts.uploadId eq uploadId }
                .orderBy(UploadParts.partNumber)
                .map { UploadPart(it[UploadParts.partNumber], it[UploadParts.size], it[UploadParts.sha256]) }
        }
}
