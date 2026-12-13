// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.AssetId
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

    fun findByIds(ids: Collection<UserId>): Map<UserId, User>

    /** The people of the organization who see every shoot, oldest first. Disabled people only when asked for. */
    fun listTeam(
        orgId: OrgId,
        includeDisabled: Boolean = false,
    ): List<User>

    fun createOrganization(org: Organization)

    fun organizationName(id: OrgId): String?

    fun create(
        user: User,
        passwordHash: String?,
    )

    /** Changes the role, the scope, the name and whether the account is disabled. */
    fun update(user: User)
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
    /** Only these shoots. Used for API keys limited to some shoots. */
    val ids: Set<String>? = null,
    /** Only shoots with a comment of a client that nobody has resolved. False: only the others. */
    val needsReview: Boolean? = null,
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

/** What happened in a shoot, for its card in the list. */
data class ShootStats(
    /** Likes of the team and the clients on all files. */
    val likes: Long = 0,
    /** Files that are marked yes. */
    val selected: Long = 0,
    val comments: Long = 0,
    val downloads: Long = 0,
    /** The share of files that are ready while others are still uploading or being processed. Else null. */
    val uploadProgress: Double? = null,
    /** A share link that works now has a password. */
    val passwordProtected: Boolean = false,
    /** Somebody is in the shoot right now (see [Presence]). */
    val live: Boolean = false,
)

/** How many shoots there are, for the filters of the list. Archived shoots are not counted. */
data class ShootCounts(
    val all: Int = 0,
    val collaboration: Int = 0,
    val presentation: Int = 0,
    val needsReview: Int = 0,
)

data class ShootView(
    val shoot: Shoot,
    val assetCount: Long,
    val stats: ShootStats = ShootStats(),
)

interface ShootRepository {
    fun create(shoot: Shoot)

    fun find(
        orgId: OrgId,
        id: ShootId,
    ): ShootView?

    /** The organization a shoot belongs to. For background work that has no signed-in user. */
    fun orgOf(id: ShootId): OrgId?

    fun list(
        orgId: OrgId,
        filter: ShootFilter,
        after: PageKey?,
        limit: Int,
    ): Page<ShootView>

    /** Counts for the filters of the list. [ids] limits them to some shoots, as for API keys. */
    fun counts(
        orgId: OrgId,
        ids: Set<String>?,
    ): ShootCounts

    fun update(shoot: Shoot)

    /** Makes the file the cover of the shoot, unless the shoot has a cover already. */
    fun setCoverIfMissing(
        id: ShootId,
        assetId: AssetId,
    )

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
    /** Who did it: a user id or a guest session id. Empty for the system. */
    val actorId: String? = null,
    val actorKind: ActorKind? = null,
    val assetId: String? = null,
)

/** The kind of person behind an action. A guest on a client link is a client. */
enum class ActorKind { TEAM, CLIENT, SYSTEM }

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

data class ApiKey(
    val id: String,
    val userId: UserId,
    val name: String,
    val prefix: String,
    val scopes: Set<app.shootbox.domain.ApiScope>,
    val shootIds: Set<ShootId>,
    val createdAt: Instant,
    val lastUsedAt: Instant? = null,
    val revokedAt: Instant? = null,
)

interface ApiKeyRepository {
    fun create(
        key: ApiKey,
        keyHash: String,
    )

    fun listActive(userId: UserId): List<ApiKey>

    fun findActiveByHash(keyHash: String): ApiKey?

    /** Returns false if the key does not exist for this user or is already revoked. */
    fun revoke(
        id: String,
        userId: UserId,
        at: Instant,
    ): Boolean

    fun touch(
        id: String,
        at: Instant,
    )
}
