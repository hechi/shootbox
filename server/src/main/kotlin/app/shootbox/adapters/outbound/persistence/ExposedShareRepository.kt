// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.persistence

import app.shootbox.application.GuestSession
import app.shootbox.application.ShareLink
import app.shootbox.application.ShareRepository
import app.shootbox.domain.AuthorKind
import app.shootbox.domain.ShareRole
import app.shootbox.domain.ShootId
import app.shootbox.domain.ShootMode
import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.count
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greater
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.lessEq
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import java.time.Instant

class ExposedShareRepository(
    private val db: Database,
) : ShareRepository {
    override fun create(link: ShareLink) {
        transaction(db) {
            ShareLinks.insert {
                it[id] = link.id
                it[shootId] = link.shootId.value
                it[token] = link.token
                it[role] = link.role.name.lowercase()
                it[permissions] = link.permissions.toJson()
                it[passwordHash] = link.passwordHash
                it[watermark] = link.watermark
                it[useBranding] = link.useBranding
                it[guestsMayRegister] = link.guestsMayRegister
                it[notify] = link.notifyOnActivity
                it[expiresAt] = link.expiresAt?.toEpochMilli()
                it[revokedAt] = link.revokedAt?.toEpochMilli()
                it[createdAt] = link.createdAt.toEpochMilli()
                it[createdBy] = link.createdBy
                it[label] = link.label
                it[mode] = link.mode.name.lowercase()
            }
        }
    }

    override fun find(id: String): ShareLink? =
        transaction(db) {
            ShareLinks
                .selectAll()
                .where { ShareLinks.id eq id }
                .singleOrNull()
                ?.toLink()
        }

    override fun findByToken(token: String): ShareLink? =
        transaction(db) {
            ShareLinks
                .selectAll()
                .where { ShareLinks.token eq token }
                .singleOrNull()
                ?.toLink()
        }

    override fun listForShoot(shootId: ShootId): List<ShareLink> =
        transaction(db) {
            ShareLinks
                .selectAll()
                .where { ShareLinks.shootId eq shootId.value }
                .orderBy(ShareLinks.createdAt to SortOrder.DESC, ShareLinks.id to SortOrder.DESC)
                .map { it.toLink() }
        }

    override fun update(link: ShareLink) {
        transaction(db) {
            ShareLinks.update({ ShareLinks.id eq link.id }) {
                it[permissions] = link.permissions.toJson()
                it[passwordHash] = link.passwordHash
                it[watermark] = link.watermark
                it[useBranding] = link.useBranding
                it[guestsMayRegister] = link.guestsMayRegister
                it[notify] = link.notifyOnActivity
                it[expiresAt] = link.expiresAt?.toEpochMilli()
                it[revokedAt] = link.revokedAt?.toEpochMilli()
                it[label] = link.label
                it[mode] = link.mode.name.lowercase()
            }
        }
    }

    override fun countSessions(shareIds: Collection<String>): Map<String, Int> {
        if (shareIds.isEmpty()) return emptyMap()
        return transaction(db) {
            val n = ShareSessions.id.count()
            ShareSessions
                .select(ShareSessions.shareId, n)
                .where { ShareSessions.shareId inList shareIds }
                .groupBy(ShareSessions.shareId)
                .associate { it[ShareSessions.shareId] to it[n].toInt() }
        }
    }

    override fun createSession(session: GuestSession) {
        transaction(db) {
            ShareSessions.insert {
                it[id] = session.id
                it[shareId] = session.shareId
                it[tokenHash] = session.tokenHash
                it[displayName] = session.displayName
                it[createdAt] = session.createdAt.toEpochMilli()
                it[expiresAt] = session.expiresAt.toEpochMilli()
                it[userId] = session.userId
            }
        }
    }

    override fun findSession(tokenHash: String): GuestSession? =
        transaction(db) {
            ShareSessions
                .selectAll()
                .where { ShareSessions.tokenHash eq tokenHash }
                .singleOrNull()
                ?.toSession()
        }

    override fun findSessionById(id: String): GuestSession? =
        transaction(db) {
            ShareSessions
                .selectAll()
                .where { ShareSessions.id eq id }
                .singleOrNull()
                ?.toSession()
        }

    override fun listSessions(
        shootId: ShootId,
        now: Instant,
    ): List<GuestSession> =
        transaction(db) {
            ShareSessions
                .join(ShareLinks, JoinType.INNER, ShareSessions.shareId, ShareLinks.id)
                .select(ShareSessions.columns)
                .where {
                    (ShareLinks.shootId eq shootId.value) and (ShareSessions.expiresAt greater now.toEpochMilli())
                }.orderBy(ShareSessions.createdAt to SortOrder.ASC, ShareSessions.id to SortOrder.ASC)
                .map { it.toSession() }
        }

    override fun renameSession(
        id: String,
        displayName: String,
    ) {
        transaction(db) {
            ShareSessions.update({ ShareSessions.id eq id }) { it[ShareSessions.displayName] = displayName }
            val guest = AuthorKind.GUEST.name.lowercase()
            Comments.update({ (Comments.authorId eq id) and (Comments.authorKind eq guest) }) {
                it[authorName] = displayName
            }
            Annotations.update({ (Annotations.authorId eq id) and (Annotations.authorKind eq guest) }) {
                it[authorName] = displayName
            }
            // the marks of the session show who set them
            ReviewStates.update({ ReviewStates.actorId eq id }) { it[updatedBy] = displayName }
        }
    }

    override fun bindSession(
        id: String,
        userId: String,
    ) {
        transaction(db) { ShareSessions.update({ ShareSessions.id eq id }) { it[ShareSessions.userId] = userId } }
    }

    override fun deleteSession(id: String) {
        transaction(db) { ShareSessions.deleteWhere { ShareSessions.id eq id } }
    }

    private fun ResultRow.toSession() =
        GuestSession(
            this[ShareSessions.id],
            this[ShareSessions.shareId],
            this[ShareSessions.tokenHash],
            this[ShareSessions.displayName],
            Instant.ofEpochMilli(this[ShareSessions.createdAt]),
            Instant.ofEpochMilli(this[ShareSessions.expiresAt]),
            this[ShareSessions.userId],
        )

    override fun deleteExpiredSessions(now: Instant): Int =
        transaction(db) { ShareSessions.deleteWhere { expiresAt lessEq now.toEpochMilli() } }

    private fun ResultRow.toLink() =
        ShareLink(
            id = this[ShareLinks.id],
            shootId = ShootId(this[ShareLinks.shootId]),
            token = this[ShareLinks.token],
            role = ShareRole.valueOf(this[ShareLinks.role].uppercase()),
            permissions = toolsFromJson(this[ShareLinks.permissions]),
            passwordHash = this[ShareLinks.passwordHash],
            watermark = this[ShareLinks.watermark],
            useBranding = this[ShareLinks.useBranding],
            notifyOnActivity = this[ShareLinks.notify],
            expiresAt = this[ShareLinks.expiresAt]?.let(Instant::ofEpochMilli),
            revokedAt = this[ShareLinks.revokedAt]?.let(Instant::ofEpochMilli),
            createdAt = Instant.ofEpochMilli(this[ShareLinks.createdAt]),
            createdBy = this[ShareLinks.createdBy],
            guestsMayRegister = this[ShareLinks.guestsMayRegister],
            label = this[ShareLinks.label],
            mode = ShootMode.valueOf(this[ShareLinks.mode].uppercase()),
        )
}
