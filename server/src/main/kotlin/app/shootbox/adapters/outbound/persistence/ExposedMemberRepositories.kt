// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.persistence

import app.shootbox.application.Invitation
import app.shootbox.application.InvitationRepository
import app.shootbox.application.MemberRepository
import app.shootbox.application.ShootMember
import app.shootbox.application.TeamInvitation
import app.shootbox.application.TeamInvitationRepository
import app.shootbox.domain.OrgId
import app.shootbox.domain.Role
import app.shootbox.domain.ShareRole
import app.shootbox.domain.ShootId
import app.shootbox.domain.UserId
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greater
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import java.time.Instant

class ExposedMemberRepository(
    private val db: Database,
) : MemberRepository {
    override fun put(member: ShootMember) {
        transaction(db) {
            val changed =
                ShootMembers.update({
                    (ShootMembers.shootId eq member.shootId.value) and
                        (ShootMembers.userId eq member.userId.value)
                }) {
                    it[role] = member.role.name.lowercase()
                }
            if (changed == 0) {
                ShootMembers.insert {
                    it[shootId] = member.shootId.value
                    it[userId] = member.userId.value
                    it[role] = member.role.name.lowercase()
                    it[addedBy] = member.addedBy.take(MAX_NAME)
                    it[createdAt] = member.createdAt.toEpochMilli()
                }
            }
        }
    }

    override fun find(
        shootId: ShootId,
        userId: UserId,
    ): ShootMember? =
        transaction(db) {
            ShootMembers
                .selectAll()
                .where { (ShootMembers.shootId eq shootId.value) and (ShootMembers.userId eq userId.value) }
                .singleOrNull()
                ?.toMember()
        }

    override fun list(shootId: ShootId): List<ShootMember> =
        transaction(db) {
            ShootMembers
                .selectAll()
                .where { ShootMembers.shootId eq shootId.value }
                .orderBy(ShootMembers.createdAt to SortOrder.ASC, ShootMembers.userId to SortOrder.ASC)
                .map { it.toMember() }
        }

    override fun remove(
        shootId: ShootId,
        userId: UserId,
    ) {
        transaction(db) {
            ShootMembers.deleteWhere {
                (ShootMembers.shootId eq shootId.value) and (ShootMembers.userId eq userId.value)
            }
        }
    }

    override fun collaboratorShoots(userId: UserId): Set<ShootId> =
        transaction(db) {
            ShootMembers
                .selectAll()
                .where { (ShootMembers.userId eq userId.value) and (ShootMembers.role eq "collaborator") }
                .map { ShootId(it[ShootMembers.shootId]) }
                .toSet()
        }

    private fun ResultRow.toMember() =
        ShootMember(
            ShootId(this[ShootMembers.shootId]),
            UserId(this[ShootMembers.userId]),
            ShareRole.valueOf(this[ShootMembers.role].uppercase()),
            this[ShootMembers.addedBy],
            Instant.ofEpochMilli(this[ShootMembers.createdAt]),
        )

    private companion object {
        const val MAX_NAME = 100
    }
}

class ExposedInvitationRepository(
    private val db: Database,
) : InvitationRepository {
    override fun create(invitation: Invitation) {
        transaction(db) {
            Invitations.insert {
                it[id] = invitation.id
                it[orgId] = invitation.orgId.value
                it[shootId] = invitation.shootId.value
                it[email] = invitation.email
                it[role] = invitation.role.name.lowercase()
                it[tokenHash] = invitation.tokenHash
                it[invitedBy] = invitation.invitedBy.take(MAX_NAME)
                it[invitedById] = invitation.invitedById
                it[message] = invitation.message
                it[claimSessionId] = invitation.claimSessionId
                it[createdAt] = invitation.createdAt.toEpochMilli()
                it[expiresAt] = invitation.expiresAt.toEpochMilli()
                it[acceptedAt] = invitation.acceptedAt?.toEpochMilli()
                it[revokedAt] = invitation.revokedAt?.toEpochMilli()
            }
        }
    }

    override fun find(id: String): Invitation? =
        transaction(db) {
            Invitations
                .selectAll()
                .where { Invitations.id eq id }
                .singleOrNull()
                ?.toInvitation()
        }

    override fun findByTokenHash(tokenHash: String): Invitation? =
        transaction(db) {
            Invitations
                .selectAll()
                .where { Invitations.tokenHash eq tokenHash }
                .singleOrNull()
                ?.toInvitation()
        }

    override fun listOpen(
        shootId: ShootId,
        now: Instant,
    ): List<Invitation> =
        transaction(db) {
            Invitations
                .selectAll()
                .where {
                    (Invitations.shootId eq shootId.value) and Invitations.acceptedAt.isNull() and
                        Invitations.revokedAt.isNull() and (Invitations.expiresAt greater now.toEpochMilli())
                }.orderBy(Invitations.createdAt to SortOrder.ASC, Invitations.id to SortOrder.ASC)
                .map { it.toInvitation() }
        }

    override fun update(invitation: Invitation) {
        transaction(db) {
            Invitations.update({ Invitations.id eq invitation.id }) {
                it[role] = invitation.role.name.lowercase()
                it[acceptedAt] = invitation.acceptedAt?.toEpochMilli()
                it[revokedAt] = invitation.revokedAt?.toEpochMilli()
                it[expiresAt] = invitation.expiresAt.toEpochMilli()
            }
        }
    }

    private fun ResultRow.toInvitation() =
        Invitation(
            id = this[Invitations.id],
            orgId = OrgId(this[Invitations.orgId]),
            shootId = ShootId(this[Invitations.shootId]),
            email = this[Invitations.email],
            role = ShareRole.valueOf(this[Invitations.role].uppercase()),
            tokenHash = this[Invitations.tokenHash],
            invitedBy = this[Invitations.invitedBy],
            invitedById = this[Invitations.invitedById],
            message = this[Invitations.message],
            claimSessionId = this[Invitations.claimSessionId],
            createdAt = Instant.ofEpochMilli(this[Invitations.createdAt]),
            expiresAt = Instant.ofEpochMilli(this[Invitations.expiresAt]),
            acceptedAt = this[Invitations.acceptedAt]?.let(Instant::ofEpochMilli),
            revokedAt = this[Invitations.revokedAt]?.let(Instant::ofEpochMilli),
        )

    private companion object {
        const val MAX_NAME = 100
    }
}

class ExposedTeamInvitationRepository(
    private val db: Database,
) : TeamInvitationRepository {
    override fun create(invitation: TeamInvitation) {
        transaction(db) {
            TeamInvitations.insert {
                it[id] = invitation.id
                it[orgId] = invitation.orgId.value
                it[email] = invitation.email
                it[role] = invitation.role.name.lowercase()
                it[tokenHash] = invitation.tokenHash
                it[invitedBy] = invitation.invitedBy.take(MAX_NAME)
                it[invitedById] = invitation.invitedById
                it[createdAt] = invitation.createdAt.toEpochMilli()
                it[expiresAt] = invitation.expiresAt.toEpochMilli()
                it[acceptedAt] = invitation.acceptedAt?.toEpochMilli()
                it[revokedAt] = invitation.revokedAt?.toEpochMilli()
            }
        }
    }

    override fun find(id: String): TeamInvitation? =
        transaction(
            db,
        ) {
            TeamInvitations
                .selectAll()
                .where { TeamInvitations.id eq id }
                .singleOrNull()
                ?.toInvitation()
        }

    override fun findByTokenHash(tokenHash: String): TeamInvitation? =
        transaction(db) {
            TeamInvitations
                .selectAll()
                .where { TeamInvitations.tokenHash eq tokenHash }
                .singleOrNull()
                ?.toInvitation()
        }

    override fun listOpen(
        orgId: OrgId,
        now: Instant,
    ): List<TeamInvitation> =
        transaction(db) {
            TeamInvitations
                .selectAll()
                .where {
                    (TeamInvitations.orgId eq orgId.value) and TeamInvitations.acceptedAt.isNull() and
                        TeamInvitations.revokedAt.isNull() and (TeamInvitations.expiresAt greater now.toEpochMilli())
                }.orderBy(TeamInvitations.createdAt to SortOrder.ASC, TeamInvitations.id to SortOrder.ASC)
                .map { it.toInvitation() }
        }

    override fun update(invitation: TeamInvitation) {
        transaction(db) {
            TeamInvitations.update({ TeamInvitations.id eq invitation.id }) {
                it[acceptedAt] = invitation.acceptedAt?.toEpochMilli()
                it[revokedAt] = invitation.revokedAt?.toEpochMilli()
            }
        }
    }

    private fun ResultRow.toInvitation() =
        TeamInvitation(
            id = this[TeamInvitations.id],
            orgId = OrgId(this[TeamInvitations.orgId]),
            email = this[TeamInvitations.email],
            role = Role.valueOf(this[TeamInvitations.role].uppercase()),
            tokenHash = this[TeamInvitations.tokenHash],
            invitedBy = this[TeamInvitations.invitedBy],
            invitedById = this[TeamInvitations.invitedById],
            createdAt = Instant.ofEpochMilli(this[TeamInvitations.createdAt]),
            expiresAt = Instant.ofEpochMilli(this[TeamInvitations.expiresAt]),
            acceptedAt = this[TeamInvitations.acceptedAt]?.let(Instant::ofEpochMilli),
            revokedAt = this[TeamInvitations.revokedAt]?.let(Instant::ofEpochMilli),
        )

    private companion object {
        const val MAX_NAME = 100
    }
}
