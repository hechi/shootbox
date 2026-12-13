// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.Email
import app.shootbox.domain.FieldError
import app.shootbox.domain.OrgId
import app.shootbox.domain.Policy
import app.shootbox.domain.Role
import app.shootbox.domain.User
import app.shootbox.domain.UserId
import app.shootbox.domain.ValidationException
import java.time.Clock
import java.time.Instant
import java.time.temporal.ChronoUnit

/** An invitation to join the team of an organization, as an admin or a collaborator. */
data class TeamInvitation(
    val id: String,
    val orgId: OrgId,
    val email: String,
    val role: Role,
    val tokenHash: String,
    val invitedBy: String,
    val invitedById: String,
    val createdAt: Instant,
    val expiresAt: Instant,
    val acceptedAt: Instant?,
    val revokedAt: Instant?,
) {
    fun isOpen(now: Instant) = acceptedAt == null && revokedAt == null && expiresAt.isAfter(now)
}

interface TeamInvitationRepository {
    fun create(invitation: TeamInvitation)

    fun find(id: String): TeamInvitation?

    fun findByTokenHash(tokenHash: String): TeamInvitation?

    /** The invitations nobody accepted, withdrew or let run out. Oldest first. */
    fun listOpen(
        orgId: OrgId,
        now: Instant,
    ): List<TeamInvitation>

    fun update(invitation: TeamInvitation)
}

enum class TeamStatus { ACTIVE, DISABLED, INVITED }

data class TeamMemberView(
    val id: String,
    val displayName: String,
    val email: String,
    val role: Role,
    val status: TeamStatus,
    val isYou: Boolean,
    val createdAt: Instant,
    val expiresAt: Instant? = null,
)

data class TeamInviteOutcome(
    val member: TeamMemberView,
    val emailSent: Boolean,
    /** Shown only when no email went out. */
    val token: String?,
)

/** What a change of a team member asks for. A field that is null stays as it is. */
data class TeamChange(
    val role: Role? = null,
    val disabled: Boolean? = null,
)

/**
 * Who may grant which role: an owner grants admin and collaborator, an admin grants collaborator. Nobody grants owner,
 * and a collaborator grants nothing.
 */
internal fun Role.mayGrant(role: Role): Boolean =
    when (this) {
        Role.OWNER -> role == Role.ADMIN || role == Role.COLLABORATOR
        Role.ADMIN -> role == Role.COLLABORATOR
        else -> false
    }

/** The team of the organization: who is in it, invitations, roles, and disabling people. */
class TeamService(
    private val users: UserRepository,
    private val invitations: TeamInvitationRepository,
    private val mail: MailSender,
    private val ids: IdGenerator,
    private val audit: AuditLog,
    private val clock: Clock,
    private val studioNameOf: (OrgId) -> String? = { null },
) {
    private fun now() = clock.instant().truncatedTo(ChronoUnit.MILLIS)

    private fun reader(p: Principal) {
        if (!Policy.canViewShoots(p.user.role) || p.user.scoped) forbidden()
    }

    private fun manager(p: Principal) {
        if (p.isApiKey) forbidden("auth.session_required")
        reader(p)
        if (!Policy.canManageOrganization(p.user.role)) forbidden()
    }

    fun list(p: Principal): List<TeamMemberView> {
        reader(p)
        val people =
            users.listTeam(p.user.orgId, includeDisabled = true).map {
                TeamMemberView(
                    it.id.value,
                    it.displayName,
                    it.email,
                    it.role,
                    if (it.disabled) TeamStatus.DISABLED else TeamStatus.ACTIVE,
                    it.id == p.user.id,
                    it.createdAt,
                )
            }
        val waiting =
            invitations.listOpen(p.user.orgId, now()).map {
                TeamMemberView(
                    it.id,
                    it.email,
                    it.email,
                    it.role,
                    TeamStatus.INVITED,
                    false,
                    it.createdAt,
                    it.expiresAt,
                )
            }
        return people + waiting
    }

    fun invite(
        p: Principal,
        email: String?,
        role: Role?,
        acceptBase: String,
    ): TeamInviteOutcome {
        manager(p)
        val errors =
            buildList {
                if (email == null || !Email.isValid(email)) add(FieldError("email", "team.email.invalid"))
                if (role == null ||
                    role !in setOf(Role.ADMIN, Role.COLLABORATOR)
                ) {
                    add(FieldError("role", "team.role.invalid"))
                }
            }
        if (errors.isNotEmpty()) throw ValidationException(errors)
        if (!p.user.role.mayGrant(role!!)) forbidden()
        val address = Email.normalize(email.orEmpty())
        if (users.findByEmail(address) != null) conflict("team.email_taken")
        if (invitations.listOpen(p.user.orgId, now()).any { it.email == address }) conflict("team.invited")
        val secret = ids.newToken()
        val at = now()
        val invitation =
            TeamInvitation(
                ids.newId(),
                p.user.orgId,
                address,
                role,
                TokenHash.of(secret),
                p.actor,
                p.user.id.value,
                at,
                at.plus(MembershipService.INVITATION_LIFETIME),
                null,
                null,
            )
        invitations.create(invitation)
        record(p, "team.invited", mapOf("role" to role.name.lowercase(), "email" to address))
        val sent = send(invitation, "$acceptBase$secret")
        val view =
            TeamMemberView(invitation.id, address, address, role, TeamStatus.INVITED, false, at, invitation.expiresAt)
        return TeamInviteOutcome(view, sent, if (sent) null else secret)
    }

    private fun send(
        invitation: TeamInvitation,
        url: String,
    ): Boolean {
        if (!mail.configured) return false
        val studio = studioNameOf(invitation.orgId)?.let { " at $it" }.orEmpty()
        val body =
            """
            ${invitation.invitedBy} invited you to join the team$studio.

            Open this link to join. It works for 14 days:
            $url
            """.trimIndent() + "\n"
        return runCatching {
            mail.send(
                Mail(invitation.email, "${invitation.invitedBy} invited you to the team", body),
            )
        }.onFailure { log.warn("An invitation to the team could not be sent by email: {}", it.message) }
            .isSuccess
    }

    fun update(
        p: Principal,
        id: String,
        change: TeamChange,
    ): TeamMemberView {
        manager(p)
        if (change.role != null && change.role !in setOf(Role.ADMIN, Role.COLLABORATOR)) {
            throw ValidationException(listOf(FieldError("role", "team.role.invalid")))
        }
        val target = teamUser(p, id)
        mayChange(p, target, change)
        val changed = target.copy(role = change.role ?: target.role, disabled = change.disabled ?: target.disabled)
        if (changed != target) {
            users.update(changed)
            if (changed.role !=
                target.role
            ) {
                record(p, "team.role_changed", mapOf("role" to changed.role.name.lowercase()))
            }
            if (changed.disabled != target.disabled) {
                record(p, if (changed.disabled) "team.disabled" else "team.enabled", emptyMap())
            }
        }
        val status = if (changed.disabled) TeamStatus.DISABLED else TeamStatus.ACTIVE
        return TeamMemberView(
            changed.id.value,
            changed.displayName,
            changed.email,
            changed.role,
            status,
            false,
            changed.createdAt,
        )
    }

    private fun teamUser(
        p: Principal,
        id: String,
    ): User {
        val found = users.listTeam(p.user.orgId, includeDisabled = true).firstOrNull { it.id.value == id }
        if (found != null) return found
        if (invitations.find(id)?.orgId == p.user.orgId) {
            throw ValidationException(listOf(FieldError("memberId", "team.invitation_fixed")))
        }
        notFound("team.member_not_found")
    }

    /** Nobody changes an owner or themselves; an admin works on collaborators; a role goes as far as one grants. */
    private fun mayChange(
        p: Principal,
        target: User,
        change: TeamChange,
    ) {
        if (target.id == p.user.id) forbidden("team.self")
        if (target.role == Role.OWNER) forbidden("team.owner_fixed")
        if (!p.user.role.mayGrant(target.role)) forbidden()
        if (change.role != null && !p.user.role.mayGrant(change.role)) forbidden()
    }

    fun withdraw(
        p: Principal,
        id: String,
    ) {
        manager(p)
        val waiting = invitations.find(id)?.takeIf { it.orgId == p.user.orgId && it.isOpen(now()) }
        if (waiting == null) {
            if (users.listTeam(p.user.orgId, includeDisabled = true).any { it.id.value == id }) {
                throw ValidationException(listOf(FieldError("memberId", "team.use_disable")))
            }
            notFound("team.member_not_found")
        }
        if (!p.user.role.mayGrant(waiting.role)) forbidden()
        invitations.update(waiting.copy(revokedAt = now()))
        record(p, "team.invitation_withdrawn", mapOf("email" to waiting.email))
    }

    private fun record(
        p: Principal,
        action: String,
        data: Map<String, String>,
    ) = audit.record(
        AuditEntry(ids.newId(), p.user.orgId, null, p.actor, action, data, now(), p.user.id.value, ActorKind.TEAM),
    )

    private companion object {
        val log: org.slf4j.Logger = org.slf4j.LoggerFactory.getLogger(TeamService::class.java)
    }
}

data class TeamInvitationDetails(
    val studioName: String?,
    val role: Role,
    val email: String,
    val invitedBy: String,
)

/** The page an invitation to the team opens, and accepting it. */
class TeamInvitationService(
    private val users: UserRepository,
    private val invitations: TeamInvitationRepository,
    private val auth: AuthService,
    private val hasher: PasswordHasher,
    private val limiter: RateLimiter,
    private val ids: IdGenerator,
    private val audit: AuditLog,
    private val clock: Clock,
    private val studioNameOf: (OrgId) -> String? = { null },
) {
    private fun now() = clock.instant().truncatedTo(ChronoUnit.MILLIS)

    private fun open(
        token: String,
        address: String,
    ): TeamInvitation {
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
    ): TeamInvitationDetails {
        val i = open(token, address)
        return TeamInvitationDetails(studioNameOf(i.orgId), i.role, i.email, i.invitedBy)
    }

    fun accept(
        token: String,
        address: String,
        displayName: String?,
        password: String?,
    ): Pair<User, LoginResult> {
        val invitation = open(token, address)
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
        if (users.findByEmail(invitation.email) != null) conflict("team.email_taken")
        val at = now()
        val user = User(UserId(ids.newId()), invitation.orgId, invitation.email, name, invitation.role, createdAt = at)
        users.create(user, hasher.hash(password.orEmpty()))
        invitations.update(invitation.copy(acceptedAt = at))
        audit.record(
            AuditEntry(
                ids.newId(),
                invitation.orgId,
                null,
                name,
                "team.joined",
                mapOf(
                    "role" to invitation.role.name.lowercase(),
                ),
                at,
                user.id.value,
                ActorKind.TEAM,
            ),
        )
        return user to auth.startSession(user)
    }
}
