// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.persistence

import app.shootbox.application.AssetCounts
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
import app.shootbox.domain.ColorLabel
import app.shootbox.domain.Flag
import app.shootbox.domain.OrgId
import app.shootbox.domain.ShootId
import org.jetbrains.exposed.v1.core.Case
import org.jetbrains.exposed.v1.core.Coalesce
import org.jetbrains.exposed.v1.core.ColumnSet
import org.jetbrains.exposed.v1.core.Expression
import org.jetbrains.exposed.v1.core.ExpressionWithColumnType
import org.jetbrains.exposed.v1.core.Join
import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greater
import org.jetbrains.exposed.v1.core.greaterEq
import org.jetbrains.exposed.v1.core.inSubQuery
import org.jetbrains.exposed.v1.core.intLiteral
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.core.less
import org.jetbrains.exposed.v1.core.notInSubQuery
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import java.time.Instant

private fun Long.toInstant(): Instant = Instant.ofEpochMilli(this)

private const val KEY_SEPARATOR = '\u0001'
private const val FOUR_STARS = 4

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
            val rank = rankOf(filter.sort)
            var where: Op<Boolean> = (Assets.shootId eq shootId.value) and reviewFilter(filter)
            if (filter.readyOnly) where = where and (Assets.state eq "ready")
            filter.kind?.let { where = where and (Assets.kind eq it.name.lowercase()) }
            after?.let { where = where and keyset(filter.sort, rank, it) }
            val order: List<Pair<Expression<*>, SortOrder>> =
                when {
                    rank != null ->
                        listOf(
                            rank to SortOrder.DESC,
                            Assets.filename to SortOrder.ASC,
                            Assets.id to SortOrder.ASC,
                        )
                    filter.sort == AssetSort.NAME ->
                        listOf(
                            Assets.filename to SortOrder.ASC,
                            Assets.id to SortOrder.ASC,
                        )
                    else -> listOf(Assets.createdAt to SortOrder.DESC, Assets.id to SortOrder.DESC)
                }
            val rows =
                withReviewOf(Assets, filter.reviewActor)
                    .selectAll()
                    .where { where }
                    .orderBy(*order.toTypedArray())
                    .limit(limit + 1)
                    .toList()
            val page = rows.take(limit)
            val next = if (rows.size > limit) nextKey(filter.sort, page.last()) else null
            AssetPage(page.map { it.toAsset() }, next)
        }

    override fun counts(
        shootId: ShootId,
        reviewActor: String,
        readyOnly: Boolean,
    ): AssetCounts =
        transaction(db) {
            val inShoot = (Assets.shootId eq shootId.value) and (if (readyOnly) Assets.state eq "ready" else Op.TRUE)
            val team = ReviewStates.actorId eq reviewActor

            fun reviewed(extra: Op<Boolean>) =
                Assets
                    .join(ReviewStates, JoinType.INNER, Assets.id, ReviewStates.assetId)
                    .selectAll()
                    .where { inShoot and team and extra }
            AssetCounts(
                all =
                    Assets
                        .selectAll()
                        .where { inShoot }
                        .count()
                        .toInt(),
                starsFourUp = reviewed(ReviewStates.stars greaterEq FOUR_STARS).count().toInt(),
                labels =
                    ColorLabel.entries
                        .associateWith { l -> reviewed(ReviewStates.label eq l.name.lowercase()).count().toInt() },
                flags =
                    Flag.entries
                        .associateWith { f -> reviewed(ReviewStates.flag eq f.name.lowercase()).count().toInt() },
                liked = reviewed(ReviewStates.liked eq true).count().toInt(),
                withComments =
                    Assets
                        .selectAll()
                        .where {
                            inShoot and
                                (Assets.id inSubQuery Comments.select(Comments.assetId))
                        }.count()
                        .toInt(),
                video =
                    Assets
                        .selectAll()
                        .where { inShoot and (Assets.kind eq "video") }
                        .count()
                        .toInt(),
            )
        }

    private fun withReviewOf(
        base: ColumnSet,
        actor: String,
    ): Join = base.join(ReviewStates, JoinType.LEFT, Assets.id, ReviewStates.assetId) { ReviewStates.actorId eq actor }

    private fun reviewFilter(f: AssetFilter): Op<Boolean> {
        var op: Op<Boolean> = Op.TRUE
        f.minStars?.let { op = op and (ReviewStates.stars greaterEq it) }
        f.label?.let { op = op and (ReviewStates.label eq it.name.lowercase()) }
        f.flag?.let { op = op and (ReviewStates.flag eq it.name.lowercase()) }
        when (f.liked) {
            true -> op = op and (ReviewStates.liked eq true)
            false -> op = op and ((ReviewStates.liked eq false) or ReviewStates.liked.isNull())
            null -> Unit
        }
        val commented = Comments.select(Comments.assetId)
        when (f.hasComments) {
            true -> op = op and (Assets.id inSubQuery commented)
            false -> op = op and (Assets.id notInSubQuery commented)
            null -> Unit
        }
        return op
    }

    /** What STARS and LIKES sort by. Assets nobody marked count as 0. */
    private fun rankOf(sort: AssetSort): ExpressionWithColumnType<Int>? =
        when (sort) {
            AssetSort.STARS -> Coalesce(ReviewStates.stars, intLiteral(0))
            AssetSort.LIKES -> Case().When(ReviewStates.liked eq true, intLiteral(1)).Else(intLiteral(0))
            else -> null
        }

    private fun keyset(
        sort: AssetSort,
        rank: ExpressionWithColumnType<Int>?,
        k: AssetPageKey,
    ): Op<Boolean> =
        when {
            rank != null -> {
                val (r, name) =
                    k.sortValue.split(KEY_SEPARATOR, limit = 2).let {
                        it[0].toInt() to
                            it.getOrElse(1) { "" }
                    }
                (rank less r) or
                    ((rank eq r) and (Assets.filename greater name)) or
                    ((rank eq r) and (Assets.filename eq name) and (Assets.id greater k.id))
            }
            sort == AssetSort.NAME ->
                (Assets.filename greater k.sortValue) or ((Assets.filename eq k.sortValue) and (Assets.id greater k.id))
            else -> {
                val ms = k.sortValue.toLong()
                (Assets.createdAt less ms) or ((Assets.createdAt eq ms) and (Assets.id less k.id))
            }
        }

    private fun nextKey(
        sort: AssetSort,
        last: ResultRow,
    ): AssetPageKey {
        val id = last[Assets.id]
        return when (sort) {
            AssetSort.NAME -> AssetPageKey(last[Assets.filename], id)
            AssetSort.DATE -> AssetPageKey(last[Assets.createdAt].toString(), id)
            AssetSort.STARS ->
                AssetPageKey("${last.getOrNull(ReviewStates.stars) ?: 0}$KEY_SEPARATOR${last[Assets.filename]}", id)
            AssetSort.LIKES ->
                AssetPageKey(
                    "${if (last.getOrNull(ReviewStates.liked) == true) 1 else 0}$KEY_SEPARATOR${last[Assets.filename]}",
                    id,
                )
        }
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
            Comments.deleteWhere { assetId eq id.value }
            Annotations.deleteWhere { assetId eq id.value }
            Revisions.deleteWhere { assetId eq id.value }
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
                it[revision] = upload.revision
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
                    revision = it[Uploads.revision],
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
