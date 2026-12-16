// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.persistence

import app.shootbox.application.AuditEntry
import app.shootbox.application.AuditLog
import app.shootbox.application.Credentials
import app.shootbox.application.Page
import app.shootbox.application.PageKey
import app.shootbox.application.SessionRepository
import app.shootbox.application.ShootCounts
import app.shootbox.application.ShootFilter
import app.shootbox.application.ShootRepository
import app.shootbox.application.ShootStats
import app.shootbox.application.ShootView
import app.shootbox.application.StoredSession
import app.shootbox.application.UserRepository
import app.shootbox.domain.AssetId
import app.shootbox.domain.OrgId
import app.shootbox.domain.Organization
import app.shootbox.domain.ReviewTools
import app.shootbox.domain.Role
import app.shootbox.domain.Shoot
import app.shootbox.domain.ShootId
import app.shootbox.domain.ShootMode
import app.shootbox.domain.ShootStatus
import app.shootbox.domain.User
import app.shootbox.domain.UserId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.v1.core.LikePattern
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.count
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.inSubQuery
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.core.less
import org.jetbrains.exposed.v1.core.lessEq
import org.jetbrains.exposed.v1.core.like
import org.jetbrains.exposed.v1.core.lowerCase
import org.jetbrains.exposed.v1.core.neq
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

private fun Instant.ms(): Long = toEpochMilli()

class ExposedUserRepository(
    private val db: Database,
) : UserRepository {
    override fun count(): Long = transaction(db) { Users.selectAll().count() }

    override fun findByEmail(email: String): Credentials? =
        transaction(db) {
            Users
                .selectAll()
                .where {
                    Users.email eq email
                }.singleOrNull()
                ?.let { Credentials(it.toUser(), it[Users.passwordHash]) }
        }

    override fun findById(id: UserId): User? =
        transaction(db) {
            Users
                .selectAll()
                .where { Users.id eq id.value }
                .singleOrNull()
                ?.toUser()
        }

    override fun findByIds(ids: Collection<UserId>): Map<UserId, User> =
        if (ids.isEmpty()) {
            emptyMap()
        } else {
            transaction(db) {
                Users
                    .selectAll()
                    .where { Users.id inList ids.map { it.value } }
                    .map { it.toUser() }
                    .associateBy { it.id }
            }
        }

    override fun listTeam(
        orgId: OrgId,
        includeDisabled: Boolean,
    ): List<User> =
        transaction(db) {
            Users
                .selectAll()
                .where {
                    (Users.orgId eq orgId.value) and (Users.role neq "client") and (Users.scoped eq false) and
                        (if (includeDisabled) Op.TRUE else (Users.disabled eq false))
                }.orderBy(Users.createdAt to SortOrder.ASC, Users.id to SortOrder.ASC)
                .map { it.toUser() }
        }

    override fun organizationName(id: OrgId): String? =
        transaction(db) {
            Organizations
                .select(Organizations.name)
                .where { Organizations.id eq id.value }
                .singleOrNull()
                ?.get(Organizations.name)
        }

    override fun createOrganization(org: Organization) {
        transaction(db) {
            Organizations.insert {
                it[id] = org.id.value
                it[name] = org.name
                it[createdAt] = org.createdAt.ms()
            }
        }
    }

    override fun create(
        user: User,
        passwordHash: String?,
    ) {
        transaction(db) {
            Users.insert {
                it[id] = user.id.value
                it[orgId] = user.orgId.value
                it[email] = user.email
                it[displayName] = user.displayName
                it[Users.passwordHash] = passwordHash
                it[role] = user.role.name.lowercase()
                it[locale] = user.locale
                it[disabled] = user.disabled
                it[createdAt] = user.createdAt.ms()
                it[scoped] = user.scoped
            }
        }
    }

    override fun update(user: User) {
        transaction(db) {
            Users.update({ Users.id eq user.id.value }) {
                it[role] = user.role.name.lowercase()
                it[scoped] = user.scoped
                it[displayName] = user.displayName
                it[disabled] = user.disabled
            }
        }
    }

    private fun org.jetbrains.exposed.v1.core.ResultRow.toUser() =
        User(
            id = UserId(this[Users.id]),
            orgId = OrgId(this[Users.orgId]),
            email = this[Users.email],
            displayName = this[Users.displayName],
            role = Role.valueOf(this[Users.role].uppercase()),
            locale = this[Users.locale],
            disabled = this[Users.disabled],
            createdAt = this[Users.createdAt].toInstant(),
            scoped = this[Users.scoped],
        )
}

class ExposedSessionRepository(
    private val db: Database,
) : SessionRepository {
    override fun create(
        session: StoredSession,
        createdAt: Instant,
    ) {
        transaction(db) {
            Sessions.insert {
                it[tokenHash] = session.tokenHash
                it[userId] = session.userId.value
                it[Sessions.createdAt] = createdAt.ms()
                it[expiresAt] = session.expiresAt.ms()
            }
        }
    }

    override fun find(tokenHash: String): StoredSession? =
        transaction(db) {
            Sessions.selectAll().where { Sessions.tokenHash eq tokenHash }.singleOrNull()?.let {
                StoredSession(it[Sessions.tokenHash], UserId(it[Sessions.userId]), it[Sessions.expiresAt].toInstant())
            }
        }

    override fun delete(tokenHash: String) {
        transaction(db) { Sessions.deleteWhere { Sessions.tokenHash eq tokenHash } }
    }

    override fun deleteExpired(now: Instant): Int =
        transaction(db) { Sessions.deleteWhere { expiresAt lessEq now.ms() } }
}

class ExposedAuditLog(
    private val db: Database,
) : AuditLog {
    override fun record(entry: AuditEntry) {
        transaction(db) {
            AuditLogs.insert {
                it[id] = entry.id
                it[orgId] = entry.orgId.value
                it[shootId] = entry.shootId?.value
                it[actor] = entry.actor
                it[action] = entry.action
                it[data] = JsonObject(entry.data.mapValues { (_, v) -> JsonPrimitive(v) }).toString()
                it[at] = entry.at.ms()
                it[actorId] = entry.actorId
                it[actorKind] = entry.actorKind?.name?.lowercase()
                it[assetId] = entry.assetId
            }
        }
    }
}

class ExposedShootRepository(
    private val db: Database,
    private val clock: java.time.Clock = java.time.Clock.systemUTC(),
) : ShootRepository {
    override fun create(shoot: Shoot) {
        transaction(db) {
            Shoots.insert {
                it[id] = shoot.id.value
                it[orgId] = shoot.orgId.value
                it[name] = shoot.name
                it[clientName] = shoot.clientName
                it[mode] = shoot.mode.name.lowercase()
                it[status] = shoot.status.name.lowercase()
                it[coverAssetId] = shoot.coverAssetId
                it[tools] = shoot.tools.toJson()
                it[tags] = JsonArray(shoot.tags.map(::JsonPrimitive)).toString()
                it[createdAt] = shoot.createdAt.ms()
                it[updatedAt] = shoot.updatedAt.ms()
            }
        }
    }

    override fun find(
        orgId: OrgId,
        id: ShootId,
    ): ShootView? =
        transaction(db) {
            Shoots
                .selectAll()
                .where { (Shoots.id eq id.value) and (Shoots.orgId eq orgId.value) }
                .singleOrNull()
                ?.let {
                    ShootView(
                        it.toShoot(),
                        assetCounts(listOf(id.value))[id.value] ?: 0,
                        shootStats(listOf(id.value), clock.millis())[id.value] ?: ShootStats(),
                    )
                }
        }

    override fun orgOf(id: ShootId): OrgId? =
        transaction(db) {
            Shoots
                .select(Shoots.orgId)
                .where { Shoots.id eq id.value }
                .singleOrNull()
                ?.let { OrgId(it[Shoots.orgId]) }
        }

    override fun list(
        orgId: OrgId,
        filter: ShootFilter,
        after: PageKey?,
        limit: Int,
    ): Page<ShootView> =
        transaction(db) {
            var where: Op<Boolean> = Shoots.orgId eq orgId.value
            where = where and
                if (filter.status != null) {
                    Shoots.status eq filter.status.name.lowercase()
                } else {
                    Shoots.status neq ShootStatus.ARCHIVED.name.lowercase()
                }
            filter.mode?.let { where = where and (Shoots.mode eq it.name.lowercase()) }
            filter.ids?.let { where = where and (Shoots.id inList it) }
            when (filter.needsReview) {
                true -> where = where and (Shoots.id inSubQuery shootsNeedingReview())
                false -> where = where and (Shoots.id notInSubQuery shootsNeedingReview())
                null -> Unit
            }
            filter.query?.trim()?.takeIf { it.isNotEmpty() }?.let { q ->
                val pattern = LikePattern("%${escapeLike(q.lowercase())}%", ESCAPE)
                where = where and (
                    (Shoots.name.lowerCase() like pattern) or
                        (Shoots.clientName.lowerCase() like pattern) or
                        (Shoots.tags.lowerCase() like pattern)
                )
            }
            after?.let { k ->
                where = where and (
                    (Shoots.createdAt less k.createdAt.ms()) or
                        ((Shoots.createdAt eq k.createdAt.ms()) and (Shoots.id less k.id))
                )
            }
            val rows =
                Shoots
                    .selectAll()
                    .where { where }
                    .orderBy(Shoots.createdAt to SortOrder.DESC, Shoots.id to SortOrder.DESC)
                    .limit(limit + 1)
                    .toList()
            val pageRows = rows.take(limit)
            val ids = pageRows.map { it[Shoots.id] }
            val counts = assetCounts(ids)
            val stats = shootStats(ids, clock.millis())
            val items =
                pageRows.map {
                    ShootView(
                        it.toShoot(),
                        counts[it[Shoots.id]] ?: 0,
                        stats[it[Shoots.id]] ?: ShootStats(),
                    )
                }
            val next =
                if (rows.size > limit) {
                    PageKey(
                        items.last().shoot.createdAt,
                        items
                            .last()
                            .shoot.id.value,
                    )
                } else {
                    null
                }
            Page(items, next)
        }

    override fun counts(
        orgId: OrgId,
        ids: Set<String>?,
    ): ShootCounts = transaction(db) { shootCounts(orgId.value, ids) }

    override fun setCoverIfMissing(
        id: ShootId,
        assetId: AssetId,
    ) {
        transaction(db) {
            Shoots.update({ (Shoots.id eq id.value) and Shoots.coverAssetId.isNull() }) {
                it[coverAssetId] =
                    assetId.value
            }
        }
    }

    override fun update(shoot: Shoot) {
        transaction(db) {
            Shoots.update({ (Shoots.id eq shoot.id.value) and (Shoots.orgId eq shoot.orgId.value) }) {
                it[name] = shoot.name
                it[clientName] = shoot.clientName
                it[mode] = shoot.mode.name.lowercase()
                it[status] = shoot.status.name.lowercase()
                it[coverAssetId] = shoot.coverAssetId
                it[tools] = shoot.tools.toJson()
                it[tags] = JsonArray(shoot.tags.map(::JsonPrimitive)).toString()
                it[updatedAt] = shoot.updatedAt.ms()
            }
        }
    }

    override fun purge(
        orgId: OrgId,
        id: ShootId,
    ) {
        transaction(db) {
            val owned = Shoots.select(Shoots.id).where { (Shoots.id eq id.value) and (Shoots.orgId eq orgId.value) }
            val assets = Assets.select(Assets.id).where { Assets.shootId inSubQuery owned }
            val links = ShareLinks.select(ShareLinks.id).where { ShareLinks.shootId inSubQuery owned }
            ShootLooks.deleteWhere { shootId inSubQuery owned }
            ShootMembers.deleteWhere { shootId inSubQuery owned }
            Invitations.deleteWhere { shootId inSubQuery owned }
            ShareSessions.deleteWhere { shareId inSubQuery links }
            ShareLinks.deleteWhere { shootId inSubQuery owned }
            ReviewSummaries.deleteWhere { assetId inSubQuery assets }
            ReviewStates.deleteWhere { assetId inSubQuery assets }
            CollectionItems.deleteWhere { assetId inSubQuery assets }
            Comments.deleteWhere { assetId inSubQuery assets }
            Annotations.deleteWhere { assetId inSubQuery assets }
            Revisions.deleteWhere { assetId inSubQuery assets }
            Renditions.deleteWhere { assetId inSubQuery assets }
            Jobs.deleteWhere { assetId inSubQuery assets }
            val uploads = Uploads.select(Uploads.id).where { Uploads.shootId inSubQuery owned }
            UploadParts.deleteWhere { uploadId inSubQuery uploads }
            Uploads.deleteWhere { shootId inSubQuery owned }
            Assets.deleteWhere { shootId inSubQuery owned }
            Shoots.deleteWhere { (Shoots.id eq id.value) and (Shoots.orgId eq orgId.value) }
        }
    }

    private fun assetCounts(shootIds: List<String>): Map<String, Long> {
        if (shootIds.isEmpty()) return emptyMap()
        val n = Assets.id.count()
        return Assets
            .select(Assets.shootId, n)
            .where { Assets.shootId inList shootIds }
            .groupBy(Assets.shootId)
            .associate { it[Assets.shootId] to it[n] }
    }

    private fun org.jetbrains.exposed.v1.core.ResultRow.toShoot() =
        Shoot(
            id = ShootId(this[Shoots.id]),
            orgId = OrgId(this[Shoots.orgId]),
            name = this[Shoots.name],
            clientName = this[Shoots.clientName],
            mode = ShootMode.valueOf(this[Shoots.mode].uppercase()),
            status = ShootStatus.valueOf(this[Shoots.status].uppercase()),
            coverAssetId = this[Shoots.coverAssetId],
            tools = toolsFromJson(this[Shoots.tools]),
            tags = Json.parseToJsonElement(this[Shoots.tags]).jsonArray.map { it.jsonPrimitive.content },
            createdAt = this[Shoots.createdAt].toInstant(),
            updatedAt = this[Shoots.updatedAt].toInstant(),
        )

    private companion object {
        const val ESCAPE = '!'

        fun escapeLike(s: String) = s.replace("!", "!!").replace("%", "!%").replace("_", "!_")
    }
}

class ExposedApiKeyRepository(
    private val db: Database,
) : app.shootbox.application.ApiKeyRepository {
    override fun create(
        key: app.shootbox.application.ApiKey,
        keyHash: String,
    ) {
        transaction(db) {
            ApiKeys.insert {
                it[id] = key.id
                it[userId] = key.userId.value
                it[name] = key.name
                it[prefix] = key.prefix
                it[ApiKeys.keyHash] = keyHash
                it[scopes] = key.scopes.joinToString(",") { s -> s.name.lowercase() }
                it[shootIds] = JsonArray(key.shootIds.map { s -> JsonPrimitive(s.value) }).toString()
                it[createdAt] = key.createdAt.ms()
            }
        }
    }

    override fun listActive(userId: UserId): List<app.shootbox.application.ApiKey> =
        transaction(db) {
            ApiKeys
                .selectAll()
                .where { (ApiKeys.userId eq userId.value) and ApiKeys.revokedAt.isNull() }
                .orderBy(ApiKeys.createdAt to SortOrder.DESC, ApiKeys.id to SortOrder.DESC)
                .map { it.toKey() }
        }

    override fun findActiveByHash(keyHash: String): app.shootbox.application.ApiKey? =
        transaction(db) {
            ApiKeys
                .selectAll()
                .where { (ApiKeys.keyHash eq keyHash) and ApiKeys.revokedAt.isNull() }
                .singleOrNull()
                ?.toKey()
        }

    override fun revoke(
        id: String,
        userId: UserId,
        at: Instant,
    ): Boolean =
        transaction(db) {
            ApiKeys.update({ (ApiKeys.id eq id) and (ApiKeys.userId eq userId.value) and ApiKeys.revokedAt.isNull() }) {
                it[revokedAt] = at.ms()
            } > 0
        }

    override fun touch(
        id: String,
        at: Instant,
    ) {
        transaction(db) { ApiKeys.update({ ApiKeys.id eq id }) { it[lastUsedAt] = at.ms() } }
    }

    private fun org.jetbrains.exposed.v1.core.ResultRow.toKey() =
        app.shootbox.application.ApiKey(
            id = this[ApiKeys.id],
            userId = UserId(this[ApiKeys.userId]),
            name = this[ApiKeys.name],
            prefix = this[ApiKeys.prefix],
            scopes =
                this[ApiKeys.scopes]
                    .split(',')
                    .filter { it.isNotEmpty() }
                    .map {
                        app.shootbox.domain.ApiScope
                            .valueOf(it.uppercase())
                    }.toSet(),
            shootIds =
                Json
                    .parseToJsonElement(
                        this[ApiKeys.shootIds],
                    ).jsonArray
                    .map { ShootId(it.jsonPrimitive.content) }
                    .toSet(),
            createdAt = this[ApiKeys.createdAt].toInstant(),
            lastUsedAt = this[ApiKeys.lastUsedAt]?.toInstant(),
            revokedAt = this[ApiKeys.revokedAt]?.toInstant(),
        )
}

internal fun ReviewTools.toJson(): String =
    JsonObject(
        mapOf(
            "stars" to JsonPrimitive(stars),
            "colorLabels" to JsonPrimitive(colorLabels),
            "flags" to JsonPrimitive(flags),
            "likes" to JsonPrimitive(likes),
            "comments" to JsonPrimitive(comments),
            "annotations" to JsonPrimitive(annotations),
            "clientUploads" to JsonPrimitive(clientUploads),
            "downloads" to JsonPrimitive(downloads),
            "approvals" to JsonPrimitive(approvals),
            "coloredFlags" to JsonPrimitive(coloredFlags),
        ),
    ).toString()

/** Keys missing in old rows fall back to the defaults, so new tools can be added without a migration. */
internal fun toolsFromJson(text: String): ReviewTools {
    val o = Json.parseToJsonElement(text).jsonObject
    val d = ReviewTools()

    fun b(
        key: String,
        default: Boolean,
    ) = o[key]?.jsonPrimitive?.booleanOrNull ?: default
    return ReviewTools(
        stars = b("stars", d.stars),
        colorLabels = b("colorLabels", d.colorLabels),
        flags = b("flags", d.flags),
        likes = b("likes", d.likes),
        comments = b("comments", d.comments),
        annotations = b("annotations", d.annotations),
        clientUploads = b("clientUploads", d.clientUploads),
        downloads = b("downloads", d.downloads),
        approvals = b("approvals", d.approvals),
        coloredFlags = b("coloredFlags", d.coloredFlags),
    )
}
