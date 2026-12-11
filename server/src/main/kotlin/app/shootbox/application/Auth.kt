// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.ApiScope
import app.shootbox.domain.Email
import app.shootbox.domain.FieldError
import app.shootbox.domain.OrgId
import app.shootbox.domain.Organization
import app.shootbox.domain.Role
import app.shootbox.domain.ShootId
import app.shootbox.domain.User
import app.shootbox.domain.UserId
import app.shootbox.domain.ValidationException
import java.security.MessageDigest
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit

/** The signed-in user for the duration of a request. */
data class Principal(
    val user: User,
    /** Null for a browser session (full access). Set for an API key. */
    val scopes: Set<ApiScope>? = null,
    /** Null or empty means all shoots of the user. */
    val shootIds: Set<ShootId>? = null,
) {
    val actor: String get() = user.displayName

    val isApiKey: Boolean get() = scopes != null

    fun allowsShoot(id: ShootId): Boolean = shootIds.isNullOrEmpty() || id in shootIds

    /** A key limited to some shoots cannot create new ones. */
    val isShootRestricted: Boolean get() = !shootIds.isNullOrEmpty()
}

data class LoginResult(
    val user: User,
    val token: String,
    val expiresAt: Instant,
)

object TokenHash {
    fun of(token: String): String =
        MessageDigest.getInstance("SHA-256").digest(token.toByteArray()).joinToString("") { "%02x".format(it) }
}

class AuthService(
    private val users: UserRepository,
    private val sessions: SessionRepository,
    private val hasher: PasswordHasher,
    private val limiter: RateLimiter,
    private val ids: IdGenerator,
    private val audit: AuditLog,
    private val clock: Clock,
    private val sessionLifetime: Duration = Duration.ofDays(SESSION_DAYS),
) {
    // Verified against when the email is unknown, so timing does not reveal which emails exist.
    private val decoyHash: String by lazy { hasher.hash(ids.newToken()) }

    fun login(
        email: String,
        password: String,
        remoteAddress: String,
    ): LoginResult {
        val normalized = Email.normalize(email)
        val emailKey = "login:email:$normalized"
        val ipKey = "login:ip:$remoteAddress"
        if (!limiter.tryAcquire(emailKey) || !limiter.tryAcquire(ipKey)) tooManyRequests("auth.too_many_attempts")

        val found = users.findByEmail(normalized)
        val ok = hasher.verify(password, found?.passwordHash ?: decoyHash)
        if (found == null ||
            !ok ||
            found.passwordHash == null ||
            found.user.disabled
        ) {
            unauthorized("auth.invalid_credentials")
        }

        limiter.reset(emailKey)
        val now = clock.instant().truncatedTo(ChronoUnit.MILLIS)
        val token = ids.newToken()
        val expires = now.plus(sessionLifetime)
        sessions.create(StoredSession(TokenHash.of(token), found.user.id, expires), now)
        audit.record(
            AuditEntry(ids.newId(), found.user.orgId, null, found.user.displayName, "auth.login", emptyMap(), now),
        )
        return LoginResult(found.user, token, expires)
    }

    fun logout(token: String) = sessions.delete(TokenHash.of(token))

    /** Resolves a session token. Returns null if unknown, expired or the user is disabled. */
    fun authenticate(token: String): Principal? {
        val hash = TokenHash.of(token)
        val session = sessions.find(hash) ?: return null
        if (!session.expiresAt.isAfter(clock.instant().truncatedTo(ChronoUnit.MILLIS))) {
            sessions.delete(hash)
            return null
        }
        val user = users.findById(session.userId)?.takeUnless { it.disabled } ?: return null
        return Principal(user)
    }

    companion object {
        const val SESSION_DAYS = 14L
    }
}

/** Creates the first owner on an empty instance. Does nothing when users exist. */
class BootstrapOwner(
    private val users: UserRepository,
    private val hasher: PasswordHasher,
    private val ids: IdGenerator,
    private val clock: Clock,
) {
    fun run(
        email: String,
        password: String,
        displayName: String,
        orgName: String,
    ): Boolean {
        if (users.count() > 0) return false
        val errors =
            buildList {
                if (!Email.isValid(email)) add(FieldError("email", "user.email.invalid"))
                if (password.length < MIN_PASSWORD) add(FieldError("password", "user.password.too_short"))
            }
        if (errors.isNotEmpty()) throw ValidationException(errors)
        val now = clock.instant().truncatedTo(ChronoUnit.MILLIS)
        val org = Organization(OrgId(ids.newId()), orgName, now)
        users.createOrganization(org)
        users.create(
            User(UserId(ids.newId()), org.id, Email.normalize(email), displayName, Role.OWNER, createdAt = now),
            hasher.hash(password),
        )
        return true
    }

    companion object {
        const val MIN_PASSWORD = 12
    }
}
