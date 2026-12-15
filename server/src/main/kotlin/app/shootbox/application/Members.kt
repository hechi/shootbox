// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.Email
import app.shootbox.domain.FieldError
import app.shootbox.domain.OrgId
import app.shootbox.domain.Policy
import app.shootbox.domain.Role
import app.shootbox.domain.ShareRole
import app.shootbox.domain.ShootId
import app.shootbox.domain.User
import app.shootbox.domain.UserId
import app.shootbox.domain.ValidationException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit

/** Somebody outside the team who is on a shoot with an account: a collaborator or a client. */
data class ShootMember(
    val shootId: ShootId,
    val userId: UserId,
    val role: ShareRole,
    val addedBy: String,
    val createdAt: Instant,
)

interface MemberRepository {
    /** Adds the person, or changes their role when they are on the shoot already. */
    fun put(member: ShootMember)

    fun find(
        shootId: ShootId,
        userId: UserId,
    ): ShootMember?

    /** Oldest first. */
    fun list(shootId: ShootId): List<ShootMember>

    fun remove(
        shootId: ShootId,
        userId: UserId,
    )

    /** The shoots where this account is a collaborator. Clients do not work on shoots, so those do not count. */
    fun collaboratorShoots(userId: UserId): Set<ShootId>
}

data class Invitation(
    val id: String,
    val orgId: OrgId,
    val shootId: ShootId,
    val email: String,
    val role: ShareRole,
    val tokenHash: String,
    val invitedBy: String,
    val invitedById: String,
    val message: String?,
    /** A guest session whose picks go to the new account. */
    val claimSessionId: String?,
    val createdAt: Instant,
    val expiresAt: Instant,
    val acceptedAt: Instant?,
    val revokedAt: Instant?,
) {
    fun isOpen(now: Instant) = acceptedAt == null && revokedAt == null && expiresAt.isAfter(now)
}

interface InvitationRepository {
    fun create(invitation: Invitation)

    fun find(id: String): Invitation?

    fun findByTokenHash(tokenHash: String): Invitation?

    /** The invitations of the shoot that nobody accepted, withdrew or let run out. Oldest first. */
    fun listOpen(
        shootId: ShootId,
        now: Instant,
    ): List<Invitation>

    fun update(invitation: Invitation)
}

data class Mail(
    val to: String,
    val subject: String,
    val body: String,
)

/** Sends email. Without a server set up, [configured] is false and nothing is sent. */
interface MailSender {
    val configured: Boolean

    /** Throws when the mail could not be handed over. */
    fun send(mail: Mail)
}

/** What a person sees of one row of the list of people on a shoot. */
enum class MemberKind { TEAM, MEMBER, GUEST, INVITED }

data class MemberView(
    val id: String,
    val kind: MemberKind,
    val displayName: String,
    val email: String?,
    val role: Role,
    val isYou: Boolean,
    val hasAccount: Boolean,
    val invitedAt: Instant? = null,
    val expiresAt: Instant? = null,
    /** For a guest, the name of the link they came through. */
    val linkLabel: String? = null,
)

data class InviteInput(
    val email: String?,
    val role: ShareRole?,
    val message: String?,
    val guestId: String?,
)

data class InviteOutcome(
    val member: MemberView,
    val emailSent: Boolean,
    /** The token of the invitation, shown only when no email went out. The route makes the address of it. */
    val token: String?,
)

data class InvitationDetails(
    val shootName: String,
    val studioName: String?,
    val role: ShareRole,
    val email: String,
    val invitedBy: String,
    val message: String?,
    val accountExists: Boolean,
)

data class Accepted(
    val user: User,
    val login: LoginResult?,
    val shootId: ShootId,
    /** For a client: the token of the link of the gallery. */
    val clientLinkToken: String?,
)

/**
 * The people on a shoot: the team, invited collaborators and clients, guests and waiting invitations. Collaborators
 * work on the shoot, clients review it. Both have accounts that only reach the shoots they are on.
 */
class MembershipService(
    private val members: MemberRepository,
    private val invitations: InvitationRepository,
    private val shoots: ShootRepository,
    private val users: UserRepository,
    private val shares: ShareRepository,
    private val shareService: ShareService,
    private val mail: MailSender,
    private val ids: IdGenerator,
    private val audit: AuditLog,
    private val clock: Clock,
    private val studioNameOf: (OrgId) -> String? = { null },
) {
    private fun now() = clock.instant().truncatedTo(ChronoUnit.MILLIS)

    private fun readable(
        p: Principal,
        shootId: ShootId,
    ) {
        if (!Policy.canViewShoots(p.user.role)) forbidden()
        if (!p.allowsShoot(shootId)) notFound("shoot.not_found")
        shoots.find(p.user.orgId, shootId) ?: notFound("shoot.not_found")
    }

    /** Whoever may invite: owners, admins and collaborators of the team, with a browser session. */
    private fun manageable(
        p: Principal,
        shootId: ShootId,
    ) {
        if (p.isApiKey) forbidden("auth.session_required")
        readable(p, shootId)
        if (!Policy.canManageShoots(p.user.role) || p.user.scoped) forbidden()
    }

    fun list(
        p: Principal,
        shootId: ShootId,
    ): List<MemberView> {
        readable(p, shootId)
        val now = now()
        val team = users.listTeam(p.user.orgId).map { it.toView(MemberKind.TEAM, it.role, p) }
        val rows = members.list(shootId)
        val accounts = users.findByIds(rows.map { it.userId })
        val invited =
            rows.mapNotNull { m ->
                accounts[m.userId]?.toView(MemberKind.MEMBER, m.role.asRole(), p, m.createdAt)
            }
        val links = shares.listForShoot(shootId).associateBy { it.id }
        val guests =
            shares
                .listSessions(shootId, now)
                .filter { it.userId == null }
                .map { s ->
                    MemberView(
                        s.id,
                        MemberKind.GUEST,
                        s.displayName,
                        null,
                        (links[s.shareId]?.role ?: ShareRole.CLIENT).asRole(),
                        isYou = false,
                        hasAccount = false,
                        invitedAt = s.createdAt,
                        linkLabel = links[s.shareId]?.label,
                    )
                }
        val waiting = invitations.listOpen(shootId, now).map { it.toView() }
        return team + invited + guests + waiting
    }

    fun invite(
        p: Principal,
        shootId: ShootId,
        input: InviteInput,
        acceptBase: String,
    ): InviteOutcome {
        manageable(p, shootId)
        val shoot = shoots.find(p.user.orgId, shootId) ?: notFound("shoot.not_found")
        val (email, role) = checkInvite(input)
        checkNotOnShoot(p.user.orgId, shootId, email)
        val guest = input.guestId?.let { guestOf(shootId, it) }
        if (role == ShareRole.CLIENT) ensureClientLink(p, shootId)
        val now = now()
        val secret = ids.newToken()
        val invitation =
            Invitation(
                id = ids.newId(),
                orgId = p.user.orgId,
                shootId = shootId,
                email = email,
                role = role,
                tokenHash = TokenHash.of(secret),
                invitedBy = p.actor,
                invitedById = p.user.id.value,
                message = input.message?.trim()?.ifEmpty { null },
                claimSessionId = guest?.id,
                createdAt = now,
                expiresAt = now.plus(INVITATION_LIFETIME),
                acceptedAt = null,
                revokedAt = null,
            )
        invitations.create(invitation)
        audit.record(
            AuditEntry(
                ids.newId(),
                p.user.orgId,
                shootId,
                p.actor,
                "member.invited",
                mapOf("role" to role.name.lowercase(), "email" to email),
                now,
                p.user.id.value,
                ActorKind.TEAM,
            ),
        )
        val sent = sendInvitation(invitation, shoot.shoot.name, p.user.orgId, "$acceptBase$secret")
        return InviteOutcome(invitation.toView(), sent, if (sent) null else secret)
    }

    private fun checkInvite(input: InviteInput): Pair<String, ShareRole> {
        val errors =
            buildList {
                if (input.email == null || !Email.isValid(input.email)) add(FieldError("email", "member.email.invalid"))
                if (input.role == null) add(FieldError("role", "member.role.invalid"))
                if ((input.message?.length ?: 0) > MAX_MESSAGE) add(FieldError("message", "member.message.too_long"))
            }
        if (errors.isNotEmpty()) throw ValidationException(errors)
        return Email.normalize(input.email.orEmpty()) to input.role!!
    }

    private fun checkNotOnShoot(
        orgId: OrgId,
        shootId: ShootId,
        email: String,
    ) {
        val existing = users.findByEmail(email)?.user
        if (existing != null) {
            if (existing.orgId != orgId) conflict("member.email_taken")
            if (!existing.scoped && existing.role != Role.CLIENT) conflict("member.is_team")
            if (members.find(shootId, existing.id) != null) conflict("member.exists")
        }
        if (invitations.listOpen(shootId, now()).any { it.email == email }) conflict("member.invited")
    }

    private fun guestOf(
        shootId: ShootId,
        sessionId: String,
    ): GuestSession {
        val session = shares.findSessionById(sessionId)
        val ofShoot = session != null && shares.find(session.shareId)?.shootId == shootId
        if (session == null || !ofShoot || session.userId != null) {
            throw ValidationException(listOf(FieldError("guestId", "member.guest.unknown")))
        }
        return session
    }

    /** A client needs a link to open the gallery by, so the shoot gets one when it has none. */
    private fun ensureClientLink(
        p: Principal,
        shootId: ShootId,
    ) {
        if (shares.activeClientLink(shootId, now()) == null) {
            shareService.create(p, shootId, ShareCreate(ShareRole.CLIENT, null, null, null, null, null, null))
        }
    }

    private fun sendInvitation(
        invitation: Invitation,
        shootName: String,
        orgId: OrgId,
        acceptUrl: String,
    ): Boolean {
        if (!mail.configured) return false
        val studio = studioNameOf(orgId)
        val what = if (invitation.role == ShareRole.CLIENT) "review" else "work on"
        val body =
            buildString {
                appendLine(
                    "${invitation.invitedBy} invited you to $what \"$shootName\"${studio?.let {
                        " at $it"
                    }.orEmpty()}.",
                )
                invitation.message?.let {
                    appendLine()
                    appendLine(it)
                }
                appendLine()
                appendLine("Open this link to join. It works for 14 days:")
                appendLine(acceptUrl)
            }
        return runCatching {
            mail.send(
                Mail(invitation.email, "${invitation.invitedBy} invited you to $shootName", body),
            )
        }.onFailure { log.warn("An invitation could not be sent by email: {}", it.message) }
            .isSuccess
    }

    fun update(
        p: Principal,
        shootId: ShootId,
        memberId: String,
        role: ShareRole?,
    ): MemberView {
        manageable(p, shootId)
        if (role == null) throw ValidationException(listOf(FieldError("role", "member.role.invalid")))
        invitations.find(memberId)?.takeIf { it.shootId == shootId && it.isOpen(now()) }?.let { open ->
            val changed = open.copy(role = role)
            if (role == ShareRole.CLIENT) ensureClientLink(p, shootId)
            invitations.update(changed)
            return changed.toView()
        }
        val account = users.findById(UserId(memberId))
        val member = account?.let { members.find(shootId, it.id) }
        if (account == null || member == null) {
            if (users.isTeam(p.user.orgId, memberId) || shares.findSessionById(memberId) != null) {
                throw ValidationException(listOf(FieldError("role", "member.role.fixed")))
            }
            notFound("member.not_found")
        }
        if (member.role == role) return account.toView(MemberKind.MEMBER, role.asRole(), p, member.createdAt)
        if (role == ShareRole.COLLABORATOR) users.promoteToCollaborator(account)
        if (role == ShareRole.CLIENT) ensureClientLink(p, shootId)
        members.put(member.copy(role = role))
        audit.record(
            AuditEntry(
                ids.newId(),
                p.user.orgId,
                shootId,
                p.actor,
                "member.role_changed",
                mapOf("role" to role.name.lowercase()),
                now(),
                p.user.id.value,
                ActorKind.TEAM,
            ),
        )
        return account.toView(MemberKind.MEMBER, role.asRole(), p, member.createdAt)
    }

    fun remove(
        p: Principal,
        shootId: ShootId,
        memberId: String,
    ) {
        manageable(p, shootId)
        val now = now()
        val waiting = invitations.find(memberId)?.takeIf { it.shootId == shootId && it.isOpen(now) }
        val account = users.findById(UserId(memberId))
        val session = shares.findSessionById(memberId)
        val removed =
            when {
                waiting != null -> invitations.update(waiting.copy(revokedAt = now)).let { "invitation" }
                account != null && members.find(shootId, account.id) != null ->
                    members.remove(shootId, account.id).let { "member" }
                session != null && shares.find(session.shareId)?.shootId == shootId ->
                    shares.deleteSession(session.id).let { "guest" }
                users.isTeam(
                    p.user.orgId,
                    memberId,
                ) -> throw ValidationException(listOf(FieldError("memberId", "member.team")))
                else -> notFound("member.not_found")
            }
        audit.record(
            AuditEntry(
                ids.newId(),
                p.user.orgId,
                shootId,
                p.actor,
                "member.removed",
                mapOf("kind" to removed),
                now,
                p.user.id.value,
                ActorKind.TEAM,
            ),
        )
    }

    companion object {
        val INVITATION_LIFETIME: Duration = Duration.ofDays(14)
        const val MAX_MESSAGE = 1000
        private val log = org.slf4j.LoggerFactory.getLogger(MembershipService::class.java)
    }
}

/**
 * Moves what a guest did to the account of the person: marks, comments and drawings. From then on the session is that
 * account, so a new session of the same account carries on with the same marks.
 */
class GuestClaims(
    private val shares: ShareRepository,
    private val members: MemberRepository,
    private val users: UserRepository,
    private val reviews: ReviewRepository,
    private val comments: CommentRepository,
    private val annotations: AnnotationRepository,
    private val audit: AuditLog,
    private val ids: IdGenerator,
    private val clock: Clock,
) {
    fun claim(
        sessionId: String,
        userId: UserId,
    ) {
        val session = shares.findSessionById(sessionId) ?: return
        val link = shares.find(session.shareId) ?: return
        val user = users.findById(userId) ?: return
        if (session.userId == userId.value) return
        shares.bindSession(session.id, userId.value)
        reviews.moveActor(session.id, userId.value)
        comments.moveAuthor(session.id, userId.value)
        annotations.moveAuthor(session.id, userId.value)
        if (members.find(link.shootId, userId) == null) {
            val now = clock.instant().truncatedTo(ChronoUnit.MILLIS)
            members.put(ShootMember(link.shootId, userId, ShareRole.CLIENT, user.displayName, now))
        }
        audit.record(
            AuditEntry(
                ids.newId(),
                user.orgId,
                link.shootId,
                user.displayName,
                "guest.claimed",
                mapOf("guest" to session.displayName),
                clock.instant().truncatedTo(ChronoUnit.MILLIS),
                user.id.value,
                ActorKind.CLIENT,
            ),
        )
    }
}
