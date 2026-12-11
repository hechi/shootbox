// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.OrgId
import app.shootbox.domain.Organization
import app.shootbox.domain.Shoot
import app.shootbox.domain.ShootId
import app.shootbox.domain.ShootMode
import app.shootbox.domain.ShootStatus
import app.shootbox.domain.User
import app.shootbox.domain.UserId
import java.time.Instant

/** A user with the stored password hash. The hash never leaves the application layer. */
data class Credentials(
    val user: User,
    val passwordHash: String?,
)

interface UserRepository {
    fun count(): Long

    fun findByEmail(email: String): Credentials?

    fun findById(id: UserId): User?

    fun createOrganization(org: Organization)

    fun create(
        user: User,
        passwordHash: String?,
    )
}

data class StoredSession(
    val tokenHash: String,
    val userId: UserId,
    val expiresAt: Instant,
)

interface SessionRepository {
    fun create(
        session: StoredSession,
        createdAt: Instant,
    )

    fun find(tokenHash: String): StoredSession?

    fun delete(tokenHash: String)

    fun deleteExpired(now: Instant): Int
}

data class ShootFilter(
    val query: String? = null,
    val mode: ShootMode? = null,
    val status: ShootStatus? = null,
)

/** Sort key of a page: newest first, ties broken by id. */
data class PageKey(
    val createdAt: Instant,
    val id: String,
)

data class Page<T>(
    val items: List<T>,
    val next: PageKey?,
)

data class ShootView(
    val shoot: Shoot,
    val assetCount: Long,
)

interface ShootRepository {
    fun create(shoot: Shoot)

    fun find(
        orgId: OrgId,
        id: ShootId,
    ): ShootView?

    fun list(
        orgId: OrgId,
        filter: ShootFilter,
        after: PageKey?,
        limit: Int,
    ): Page<ShootView>

    fun update(shoot: Shoot)

    /** Deletes the shoot and everything that hangs off it. */
    fun purge(
        orgId: OrgId,
        id: ShootId,
    )
}

data class AuditEntry(
    val id: String,
    val orgId: OrgId,
    val shootId: ShootId?,
    val actor: String,
    val action: String,
    val data: Map<String, String>,
    val at: Instant,
)

interface AuditLog {
    fun record(entry: AuditEntry)
}

interface PasswordHasher {
    fun hash(password: String): String

    fun verify(
        password: String,
        hash: String,
    ): Boolean
}

interface RateLimiter {
    /** Counts one attempt for [key]. Returns false when the limit is exceeded. */
    fun tryAcquire(key: String): Boolean

    /** Forgets the attempts for [key], for example after a successful login. */
    fun reset(key: String)
}

interface IdGenerator {
    fun newId(): String

    /** A random secret for session tokens, URL-safe. */
    fun newToken(): String
}
