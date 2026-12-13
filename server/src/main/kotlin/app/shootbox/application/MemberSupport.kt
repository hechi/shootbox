// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.OrgId
import app.shootbox.domain.Role
import app.shootbox.domain.ShareRole
import app.shootbox.domain.ShootId
import app.shootbox.domain.User
import java.time.Instant

/** The longest display name of a person who made an account. */
internal const val MAX_DISPLAY_NAME = 80

internal fun ShareRole.asRole() = if (this == ShareRole.COLLABORATOR) Role.COLLABORATOR else Role.CLIENT

internal fun User.toView(
    kind: MemberKind,
    role: Role,
    asker: Principal,
    at: Instant? = null,
) = MemberView(id.value, kind, displayName, email, role, id == asker.user.id, hasAccount = true, invitedAt = at)

internal fun Invitation.toView() =
    MemberView(id, MemberKind.INVITED, email, email, role.asRole(), false, false, createdAt, expiresAt)

/** The link a client opens the gallery by: the newest open one without a password. */
internal fun ShareRepository.activeClientLink(
    shootId: ShootId,
    now: Instant,
): ShareLink? =
    listForShoot(shootId).firstOrNull {
        it.role == ShareRole.CLIENT &&
            it.revokedAt == null &&
            it.passwordHash == null &&
            (it.expiresAt == null || it.expiresAt.isAfter(now))
    }

internal fun UserRepository.isTeam(
    orgId: OrgId,
    id: String,
) = listTeam(orgId).any { it.id.value == id }

/** A client who becomes a collaborator somewhere is a collaborator of that shoot only: the account is scoped. */
internal fun UserRepository.promoteToCollaborator(account: User) {
    if (account.role == Role.CLIENT) update(account.copy(role = Role.COLLABORATOR, scoped = true))
}
