// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.Branding
import app.shootbox.domain.FieldError
import app.shootbox.domain.OrgId
import app.shootbox.domain.Policy
import app.shootbox.domain.ReviewTools
import app.shootbox.domain.ReviewToolsPatch
import app.shootbox.domain.Role
import app.shootbox.domain.ShareRole
import app.shootbox.domain.Shoot
import app.shootbox.domain.ShootId
import app.shootbox.domain.ShootLook
import app.shootbox.domain.ShootMode
import app.shootbox.domain.ShootStatus
import app.shootbox.domain.User
import app.shootbox.domain.ValidationException
import app.shootbox.domain.limitedBy
import app.shootbox.domain.merge
import app.shootbox.domain.withLook
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit

data class ShareLink(
    val id: String,
    val shootId: ShootId,
    /** The secret in the link. It is stored as is, so the owner can copy the link again. */
    val token: String,
    val role: ShareRole,
    val permissions: ReviewTools,
    val passwordHash: String?,
    val watermark: Boolean,
    val useBranding: Boolean,
    val notifyOnActivity: Boolean,
    val expiresAt: Instant?,
    val revokedAt: Instant?,
    val createdAt: Instant,
    val createdBy: String,
    /** Guests may make an account (the people list offers it, and so does the gallery). */
    val guestsMayRegister: Boolean = false,
    /** The name the photographer gives the link, to tell the links of a shoot apart. */
    val label: String = "Link",
    /** How the gallery opens on this link. */
    val mode: ShootMode = ShootMode.COLLABORATION,
)

data class GuestSession(
    val id: String,
    val shareId: String,
    val tokenHash: String,
    val displayName: String,
    val createdAt: Instant,
    val expiresAt: Instant,
    /** The account that claimed the session. From then on the session is that account. */
    val userId: String? = null,
)

/** The sessions of guests, for the list of people on a shoot and for claiming. */
interface GuestSessionAdmin {
    fun findSessionById(id: String): GuestSession?

    /** The sessions that are still good on any link of the shoot, oldest first. */
    fun listSessions(
        shootId: ShootId,
        now: Instant,
    ): List<GuestSession>

    /** Gives the session a new name, and with it the comments, drawings and marks it made. */
    fun renameSession(
        id: String,
        displayName: String,
    )

    fun bindSession(
        id: String,
        userId: String,
    )

    fun deleteSession(id: String)
}

interface ShareRepository : GuestSessionAdmin {
    fun create(link: ShareLink)

    fun find(id: String): ShareLink?

    fun findByToken(token: String): ShareLink?

    fun listForShoot(shootId: ShootId): List<ShareLink>

    fun update(link: ShareLink)

    fun createSession(session: GuestSession)

    fun findSession(tokenHash: String): GuestSession?

    fun deleteExpiredSessions(now: Instant): Int

    /** How many sessions were started on each of the links, the ones that ended and were not swept yet included. */
    fun countSessions(shareIds: Collection<String>): Map<String, Int>
}

data class ShareCreate(
    val role: ShareRole?,
    val permissions: ReviewToolsPatch?,
    val password: String?,
    val watermark: Boolean?,
    val useBranding: Boolean?,
    val notifyOnActivity: Boolean?,
    val expiresAt: Instant?,
    val guestsMayRegister: Boolean? = null,
    val label: String? = null,
    val mode: ShootMode? = null,
)

/** A field the caller sent explicitly. [Absent] leaves it alone, [Value] with null clears it. */
sealed interface Change<out T> {
    data object Absent : Change<Nothing>

    data class Value<T>(
        val value: T?,
    ) : Change<T>
}

data class ShareUpdate(
    val permissions: ReviewToolsPatch? = null,
    val password: Change<String> = Change.Absent,
    val watermark: Boolean? = null,
    val useBranding: Boolean? = null,
    val notifyOnActivity: Boolean? = null,
    val expiresAt: Change<Instant> = Change.Absent,
    val revoked: Boolean? = null,
    val guestsMayRegister: Boolean? = null,
    val label: String? = null,
    val mode: ShootMode? = null,
    val role: ShareRole? = null,
)

data class SharePublicInfo(
    val shootName: String,
    val mode: ShootMode,
    val passwordRequired: Boolean,
    /** The name of the photographer's organization, shown as the brand of the gallery. */
    val studioName: String? = null,
    val branding: Branding = Branding(),
    val guestsMayRegister: Boolean = false,
)

/** Who a guest is on their link, for the pages of the gallery. */
data class GuestInfo(
    val principal: GuestPrincipal,
    val shootName: String,
    val studioName: String?,
    val clientName: String? = null,
    val coverAssetId: String? = null,
    val shootDate: Instant? = null,
    val branding: Branding = Branding(),
    val hasAccount: Boolean = false,
    val guestsMayRegister: Boolean = false,
)

data class GuestSessionResult(
    val token: String,
    val session: GuestSession,
    val principal: GuestPrincipal,
)

class ShareService(
    private val shares: ShareRepository,
    private val shoots: ShootRepository,
    private val hasher: PasswordHasher,
    private val ids: IdGenerator,
    private val audit: AuditLog,
    private val clock: Clock,
) {
    private fun now() = clock.instant().truncatedTo(ChronoUnit.MILLIS)

    // ---- for the photographer ----

    private fun manageable(
        p: Principal,
        shootId: ShootId,
    ): Shoot {
        if (!Policy.canManageShoots(p.user.role)) forbidden()
        if (!p.allowsShoot(shootId)) notFound("shoot.not_found")
        return shoots.find(p.user.orgId, shootId)?.shoot ?: notFound("shoot.not_found")
    }

    private fun manageableLink(
        p: Principal,
        id: String,
    ): Pair<ShareLink, Shoot> {
        if (!Policy.canManageShoots(p.user.role)) forbidden()
        val link = shares.find(id) ?: notFound("share.not_found")
        return link to manageable(p, link.shootId)
    }

    fun create(
        p: Principal,
        shootId: ShootId,
        input: ShareCreate,
    ): ShareLink {
        val shoot = manageable(p, shootId)
        val errors = validate(input.password, input.expiresAt, input.label)
        if (errors.isNotEmpty()) throw ValidationException(errors)
        if (input.role == null) throw ValidationException(listOf(FieldError("role", "share.role.required")))
        val link =
            ShareLink(
                id = ids.newId(),
                shootId = shootId,
                token = ids.newToken(),
                role = input.role,
                permissions = shoot.tools.merge(input.permissions),
                passwordHash = input.password?.let(hasher::hash),
                watermark = input.watermark ?: false,
                useBranding = input.useBranding ?: true,
                notifyOnActivity = input.notifyOnActivity ?: true,
                expiresAt = input.expiresAt,
                revokedAt = null,
                createdAt = now(),
                createdBy = p.user.id.value,
                guestsMayRegister = input.guestsMayRegister ?: false,
                label = input.label?.trim() ?: "Link ${shares.listForShoot(shootId).size + 1}",
                mode = input.mode ?: shoot.mode,
            )
        shares.create(link)
        // the first link takes a shoot out of draft: it is shared now
        if (shoot.status == ShootStatus.DRAFT) {
            val shared = if (shoot.mode == ShootMode.PRESENTATION) ShootStatus.PRESENTING else ShootStatus.COLLABORATING
            shoots.update(shoot.copy(status = shared, updatedAt = now()))
        }
        record(p, link, "share.created", mapOf("role" to link.role.name.lowercase()))
        return link
    }

    fun list(
        p: Principal,
        shootId: ShootId,
    ): List<ShareLink> {
        if (!Policy.canViewShoots(p.user.role)) forbidden()
        if (!p.allowsShoot(shootId)) notFound("shoot.not_found")
        shoots.find(p.user.orgId, shootId) ?: notFound("shoot.not_found")
        return shares.listForShoot(shootId)
    }

    /** How many people opened each of the links. */
    fun peopleCounts(links: List<ShareLink>): Map<String, Int> = shares.countSessions(links.map { it.id })

    fun update(
        p: Principal,
        id: String,
        change: ShareUpdate,
    ): ShareLink {
        val (link, shoot) = manageableLink(p, id)
        val errors =
            validate(
                (change.password as? Change.Value)?.value,
                (change.expiresAt as? Change.Value)?.value,
                change.label,
            )
        if (errors.isNotEmpty()) throw ValidationException(errors)
        val next = link.changedBy(change, hasher, now())
        if (next == link) return link
        shares.update(next)
        val revoked = link.revokedAt == null && next.revokedAt != null
        audit.record(
            AuditEntry(
                ids.newId(),
                p.user.orgId,
                shoot.id,
                p.actor,
                if (revoked) "share.revoked" else "share.updated",
                mapOf("share" to link.id),
                now(),
                p.user.id.value,
                ActorKind.TEAM,
            ),
        )
        return next
    }

    /** Revoking twice is fine. */
    fun revoke(
        p: Principal,
        id: String,
    ) {
        update(p, id, ShareUpdate(revoked = true))
    }

    private fun validate(
        password: String?,
        expiresAt: Instant?,
        label: String? = null,
    ): List<FieldError> =
        buildList {
            if (label != null) {
                val clean = label.trim()
                if (clean.isEmpty() || clean.length > MAX_LABEL || clean.any { it.isISOControl() }) {
                    add(FieldError("label", "share.label.invalid"))
                }
            }
            if (password != null && password.length !in MIN_PASSWORD..MAX_PASSWORD) {
                add(FieldError("password", "share.password.length"))
            }
            if (expiresAt != null && !expiresAt.isAfter(now())) add(FieldError("expiresAt", "share.expires_at.past"))
        }

    private fun record(
        p: Principal,
        link: ShareLink,
        action: String,
        data: Map<String, String> = emptyMap(),
    ) = audit.record(
        AuditEntry(
            ids.newId(),
            p.user.orgId,
            link.shootId,
            p.actor,
            action,
            data + ("share" to link.id),
            now(),
            p.user.id.value,
            ActorKind.TEAM,
        ),
    )

    companion object {
        const val MIN_PASSWORD = 6
        const val MAX_PASSWORD = 256
        const val MAX_LABEL = 80
    }
}

private fun ShareLink.changedBy(
    change: ShareUpdate,
    hasher: PasswordHasher,
    now: Instant,
) = copy(
    permissions = change.permissions?.let { permissions.merge(it) } ?: permissions,
    passwordHash =
        when (val c = change.password) {
            Change.Absent -> passwordHash
            is Change.Value -> c.value?.let(hasher::hash)
        },
    watermark = change.watermark ?: watermark,
    useBranding = change.useBranding ?: useBranding,
    notifyOnActivity = change.notifyOnActivity ?: notifyOnActivity,
    guestsMayRegister = change.guestsMayRegister ?: guestsMayRegister,
    label = change.label?.trim() ?: label,
    role = change.role ?: role,
    mode = change.mode ?: mode,
    expiresAt = change.expiresAt.or(expiresAt),
    revokedAt = revokedAfter(change.revoked, revokedAt, now),
)

private fun <T> Change<T>.or(current: T?): T? =
    when (this) {
        Change.Absent -> current
        is Change.Value -> value
    }

private fun revokedAfter(
    revoked: Boolean?,
    current: Instant?,
    now: Instant,
): Instant? =
    when (revoked) {
        true -> current ?: now
        false -> null
        null -> current
    }

/** The side of people with a link: what they may see before they join, joining, and recognizing their session. */
class GuestService(
    private val shares: ShareRepository,
    private val shoots: ShootRepository,
    private val hasher: PasswordHasher,
    private val limiter: RateLimiter,
    private val ids: IdGenerator,
    private val audit: AuditLog,
    private val clock: Clock,
    private val sessionLifetime: Duration = Duration.ofDays(SESSION_DAYS),
    private val studioNameOf: (OrgId) -> String? = { null },
    private val brandingOf: (OrgId) -> Branding = { Branding() },
    private val shootLookOf: (ShootId) -> ShootLook? = { null },
    /** Where a signed-in client is put on the shoot of the link they open. */
    private val members: MemberRepository? = null,
) {
    private fun now() = clock.instant().truncatedTo(ChronoUnit.MILLIS)

    private fun usable(link: ShareLink): Shoot {
        if (link.revokedAt != null) gone("share.revoked")
        if (link.expiresAt != null && !link.expiresAt.isAfter(now())) gone("share.expired")
        val org = shoots.orgOf(link.shootId) ?: gone("share.unavailable")
        val shoot = shoots.find(org, link.shootId)?.shoot ?: gone("share.unavailable")
        if (shoot.status == ShootStatus.ARCHIVED) gone("share.unavailable")
        return shoot
    }

    private fun linkByToken(
        token: String,
        address: String,
    ): ShareLink {
        if (!limiter.tryAcquire("share:ip:$address")) tooManyRequests("share.too_many_attempts")
        return shares.findByToken(token) ?: notFound("share.not_found")
    }

    /**
     * What a link shows: the organization's branding with what the shoot sets for itself on top. A link with "Your
     * branding" off shows the default look, whatever was chosen.
     */
    private fun lookFor(
        link: ShareLink,
        shoot: Shoot,
    ): Branding = if (link.useBranding) brandingOf(shoot.orgId).withLook(shootLookOf(shoot.id)) else Branding()

    fun publicInfo(
        token: String,
        address: String,
    ): SharePublicInfo {
        val link = linkByToken(token, address)
        val shoot = usable(link)
        val look = lookFor(link, shoot)
        return SharePublicInfo(
            shootLookOf(shoot.id)?.galleryTitle ?: shoot.name,
            link.mode,
            link.passwordHash != null,
            look.studioName ?: studioNameOf(shoot.orgId),
            look,
            link.guestsMayRegister,
        )
    }

    /** The guest of this link. A session of another link, or none, is refused as if it were not valid. */
    fun me(
        token: String,
        address: String,
        actor: Actor,
    ): GuestInfo {
        val guest = (actor as? Actor.Guest)?.guest ?: unauthorized("share.session_invalid")
        val link = linkByToken(token, address)
        if (link.id != guest.shareId) unauthorized("share.session_invalid")
        val shoot = usable(link)
        return GuestInfo(
            guest,
            shootLookOf(shoot.id)?.galleryTitle ?: shoot.name,
            lookFor(link, shoot).studioName ?: studioNameOf(shoot.orgId),
            shoot.clientName,
            shoot.coverAssetId,
            shoot.createdAt,
            lookFor(link, shoot),
            guest.accountId != null,
            link.guestsMayRegister,
        )
    }

    /**
     * The guest of this link gives themselves another name. Their comments and drawings carry it from now on. A session
     * that is a client's account is named by the account.
     */
    fun rename(
        token: String,
        address: String,
        actor: Actor,
        displayName: String?,
    ): GuestInfo {
        val guest = (actor as? Actor.Guest)?.guest ?: unauthorized("share.session_invalid")
        val link = linkByToken(token, address)
        if (link.id != guest.shareId) unauthorized("share.session_invalid")
        val shoot = usable(link)
        if (guest.accountId != null) conflict("share.session_is_account")
        val name = cleanName(displayName)
        if (name != guest.displayName) {
            shares.renameSession(guest.sessionId, name)
            audit.record(
                AuditEntry(
                    ids.newId(),
                    shoot.orgId,
                    shoot.id,
                    name,
                    "guest.renamed",
                    mapOf("share" to link.id, "previous" to guest.displayName, "displayName" to name),
                    now(),
                    guest.sessionId,
                    if (link.role == ShareRole.CLIENT) ActorKind.CLIENT else ActorKind.TEAM,
                ),
            )
        }
        return me(token, address, Actor.Guest(guest.copy(displayName = name)))
    }

    /** The link a guest session belongs to, checked against the address they came by. */
    fun linkOf(
        token: String,
        address: String,
        guest: GuestPrincipal,
    ): ShareLink {
        val link = linkByToken(token, address)
        if (link.id != guest.shareId) unauthorized("share.session_invalid")
        usable(link)
        return link
    }

    fun openSession(
        token: String,
        address: String,
        displayName: String?,
        password: String?,
        /** A signed-in client: the session is their account, and they need not give a name. */
        account: Principal? = null,
    ): GuestSessionResult {
        val link = linkByToken(token, address)
        val shoot = usable(link)
        val bound = account?.user?.takeIf { it.role == Role.CLIENT && !it.disabled }
        val name = bound?.displayName ?: cleanName(displayName)
        if (link.passwordHash != null) checkPassword(link, password)
        val now = now()
        val secret = ids.newToken()
        val expires = listOfNotNull(now.plus(sessionLifetime), link.expiresAt).min()
        val session = GuestSession(ids.newId(), link.id, TokenHash.of(secret), name, now, expires, bound?.id?.value)
        shares.createSession(session)
        if (bound != null) putOnShoot(shoot.id, bound, now)
        audit.record(
            AuditEntry(
                ids.newId(),
                shoot.orgId,
                shoot.id,
                name,
                "guest.joined",
                mapOf("share" to link.id),
                now,
                bound?.id?.value ?: session.id,
                if (link.role == ShareRole.CLIENT) ActorKind.CLIENT else ActorKind.TEAM,
            ),
        )
        return GuestSessionResult(secret, session, principal(session, link, shoot))
    }

    private fun putOnShoot(
        shootId: ShootId,
        user: User,
        now: Instant,
    ) {
        val repo = members ?: return
        if (repo.find(shootId, user.id) == null) {
            repo.put(ShootMember(shootId, user.id, ShareRole.CLIENT, user.displayName, now))
        }
    }

    private fun checkPassword(
        link: ShareLink,
        password: String?,
    ) {
        if (password.isNullOrEmpty()) unauthorized("share.password_required")
        val key = "share:pw:${link.id}"
        if (!limiter.tryAcquire(key)) tooManyRequests("share.too_many_attempts")
        if (!hasher.verify(password, link.passwordHash.orEmpty())) unauthorized("share.password_invalid")
        limiter.reset(key)
    }

    private fun cleanName(raw: String?): String {
        val name = raw?.trim().orEmpty()
        if (name.isEmpty() || name.length > MAX_NAME || name.any { it.isISOControl() }) {
            throw ValidationException(listOf(FieldError("displayName", "share.display_name.invalid")))
        }
        return name
    }

    /** Resolves a guest session token. Null if unknown or expired, or its link is revoked, expired or archived. */
    fun authenticate(token: String): GuestPrincipal? {
        val session = shares.findSession(TokenHash.of(token)) ?: return null
        if (!session.expiresAt.isAfter(now())) return null
        val link = shares.find(session.shareId) ?: return null
        val shoot = runCatching { usable(link) }.getOrNull() ?: return null
        return principal(session, link, shoot)
    }

    private fun principal(
        session: GuestSession,
        link: ShareLink,
        shoot: Shoot,
    ) = GuestPrincipal(
        session.id,
        link.id,
        link.shootId,
        shoot.orgId,
        session.displayName,
        link.role,
        link.permissions.limitedBy(shoot.tools),
        session.createdAt,
        actorId = session.userId ?: session.id,
        accountId = session.userId,
    )

    fun sweep() = shares.deleteExpiredSessions(now())

    companion object {
        const val SESSION_DAYS = 30L
        const val MAX_NAME = 80
    }
}
