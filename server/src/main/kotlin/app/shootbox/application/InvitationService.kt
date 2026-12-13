// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.FieldError
import app.shootbox.domain.OrgId
import app.shootbox.domain.Role
import app.shootbox.domain.ShareRole
import app.shootbox.domain.User
import app.shootbox.domain.UserId
import app.shootbox.domain.ValidationException
import java.time.Clock
import java.time.temporal.ChronoUnit

/** The page an invitation opens, and accepting it: an account is made, or the one that exists is put on the shoot. */
class InvitationService(
    private val members: MemberRepository,
    private val invitations: InvitationRepository,
    private val shoots: ShootRepository,
    private val users: UserRepository,
    private val shares: ShareRepository,
    private val auth: AuthService,
    private val claims: GuestClaims,
    private val hasher: PasswordHasher,
    private val limiter: RateLimiter,
    private val ids: IdGenerator,
    private val audit: AuditLog,
    private val clock: Clock,
    private val studioNameOf: (OrgId) -> String? = { null },
) {
    private fun now() = clock.instant().truncatedTo(ChronoUnit.MILLIS)

    private fun openInvitation(
        token: String,
        address: String,
    ): Invitation {
        if (!limiter.tryAcquire("invite:ip:$address")) tooManyRequests("invitation.too_many_attempts")
        val invitation = invitations.findByTokenHash(TokenHash.of(token)) ?: notFound("invitation.not_found")
        if (invitation.acceptedAt != null) gone("invitation.used")
        if (invitation.revokedAt != null) gone("invitation.withdrawn")
        if (!invitation.expiresAt.isAfter(now())) gone("invitation.expired")
        return invitation
    }

    fun details(
        token: String,
        address: String,
    ): InvitationDetails {
        val invitation = openInvitation(token, address)
        val shoot = shoots.find(invitation.orgId, invitation.shootId) ?: gone("invitation.withdrawn")
        return InvitationDetails(
            shoot.shoot.name,
            studioNameOf(invitation.orgId),
            invitation.role,
            invitation.email,
            invitation.invitedBy,
            invitation.message,
            users.findByEmail(invitation.email) != null,
        )
    }

    /**
     * Makes the account of the invited address (or, when it has one, needs the person to be signed in with it), puts it
     * on the shoot and, for a new account, signs it in.
     */
    fun accept(
        token: String,
        address: String,
        signedIn: Principal?,
        displayName: String?,
        password: String?,
    ): Accepted {
        val invitation = openInvitation(token, address)
        shoots.find(invitation.orgId, invitation.shootId) ?: gone("invitation.withdrawn")
        val existing = users.findByEmail(invitation.email)?.user
        val (user, login) =
            if (existing != null) {
                if (signedIn?.user?.id != existing.id) unauthorized("invitation.sign_in_required")
                existing to null
            } else {
                newAccount(invitation, displayName, password).let { it to auth.startSession(it) }
            }
        val now = now()
        members.put(ShootMember(invitation.shootId, user.id, invitation.role, invitation.invitedBy, now))
        if (invitation.role == ShareRole.COLLABORATOR) users.promoteToCollaborator(user)
        invitation.claimSessionId?.let { sessionId -> claims.claim(sessionId, user.id) }
        invitations.update(invitation.copy(acceptedAt = now))
        audit.record(
            AuditEntry(
                ids.newId(),
                invitation.orgId,
                invitation.shootId,
                user.displayName,
                "member.joined",
                mapOf("role" to invitation.role.name.lowercase()),
                now,
                user.id.value,
                ActorKind.CLIENT,
            ),
        )
        val link =
            if (invitation.role ==
                ShareRole.CLIENT
            ) {
                shares.activeClientLink(invitation.shootId, now)?.token
            } else {
                null
            }
        return Accepted(user, login, invitation.shootId, link)
    }

    private fun newAccount(
        invitation: Invitation,
        displayName: String?,
        password: String?,
    ): User {
        val name = displayName?.trim().orEmpty()
        val errors =
            buildList {
                if (name.isEmpty() || name.length > MAX_DISPLAY_NAME || name.any { it.isISOControl() }) {
                    add(FieldError("displayName", "user.display_name.invalid"))
                }
                if ((password?.length ?: 0) <
                    BootstrapOwner.MIN_PASSWORD
                ) {
                    add(FieldError("password", "user.password.too_short"))
                }
            }
        if (errors.isNotEmpty()) throw ValidationException(errors)
        val collaborator = invitation.role == ShareRole.COLLABORATOR
        val user =
            User(
                id = UserId(ids.newId()),
                orgId = invitation.orgId,
                email = invitation.email,
                displayName = name,
                role = if (collaborator) Role.COLLABORATOR else Role.CLIENT,
                createdAt = now(),
                scoped = collaborator,
            )
        users.create(user, hasher.hash(password.orEmpty()))
        return user
    }
}
