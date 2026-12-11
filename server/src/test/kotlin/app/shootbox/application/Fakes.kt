// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.OrgId
import app.shootbox.domain.Organization
import app.shootbox.domain.Role
import app.shootbox.domain.Shoot
import app.shootbox.domain.ShootId
import app.shootbox.domain.User
import app.shootbox.domain.UserId
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

class MutableClock(
    var now: Instant = Instant.parse("2026-12-11T10:00:00Z"),
) : Clock() {
    override fun getZone() = ZoneOffset.UTC

    override fun withZone(zone: java.time.ZoneId?) = this

    override fun instant(): Instant = now

    fun advance(d: Duration) {
        now = now.plus(d)
    }
}

class FakeUsers : UserRepository {
    val orgs = mutableListOf<Organization>()
    val users = mutableMapOf<UserId, Credentials>()

    override fun count() = users.size.toLong()

    override fun findByEmail(email: String) = users.values.firstOrNull { it.user.email == email }

    override fun findById(id: UserId) = users[id]?.user

    override fun createOrganization(org: Organization) {
        orgs += org
    }

    override fun create(
        user: User,
        passwordHash: String?,
    ) {
        users[user.id] = Credentials(user, passwordHash)
    }
}

class FakeSessions : SessionRepository {
    val rows = mutableMapOf<String, StoredSession>()

    override fun create(
        session: StoredSession,
        createdAt: Instant,
    ) {
        rows[session.tokenHash] = session
    }

    override fun find(tokenHash: String) = rows[tokenHash]

    override fun delete(tokenHash: String) {
        rows.remove(tokenHash)
    }

    override fun deleteExpired(now: Instant): Int {
        val old = rows.filterValues { !it.expiresAt.isAfter(now) }.keys
        rows.keys.removeAll(old)
        return old.size
    }
}

class FakeShoots : ShootRepository {
    val rows = linkedMapOf<ShootId, Shoot>()

    override fun create(shoot: Shoot) {
        rows[shoot.id] = shoot
    }

    override fun find(
        orgId: OrgId,
        id: ShootId,
    ) = rows[id]?.takeIf { it.orgId == orgId }?.let { ShootView(it, 0) }

    override fun list(
        orgId: OrgId,
        filter: ShootFilter,
        after: PageKey?,
        limit: Int,
    ): Page<ShootView> =
        Page(
            rows.values
                .filter { it.orgId == orgId }
                .take(limit)
                .map { ShootView(it, 0) },
            null,
        )

    override fun update(shoot: Shoot) {
        rows[shoot.id] = shoot
    }

    override fun purge(
        orgId: OrgId,
        id: ShootId,
    ) {
        rows.remove(id)
    }
}

class RecordingAudit : AuditLog {
    val entries = mutableListOf<AuditEntry>()

    override fun record(entry: AuditEntry) {
        entries += entry
    }
}

/** Not a real hash: fast and deterministic, so use case tests do not pay for Argon2. */
class PlainHasher : PasswordHasher {
    override fun hash(password: String) = "plain:$password"

    override fun verify(
        password: String,
        hash: String,
    ) = hash == "plain:$password"
}

class CountingIds : IdGenerator {
    private var n = 0

    override fun newId() = "00000000-0000-4000-8000-%012d".format(++n)

    override fun newToken() = "token-${++n}"
}

class SimpleLimiter(
    private val max: Int,
) : RateLimiter {
    private val counts = mutableMapOf<String, Int>()

    override fun tryAcquire(key: String): Boolean {
        val c = (counts[key] ?: 0) + 1
        counts[key] = c
        return c <= max
    }

    override fun reset(key: String) {
        counts.remove(key)
    }
}

fun testUser(
    role: Role = Role.OWNER,
    org: String = "org-1",
    id: String = "user-1",
    name: String = "Han Solo",
) = User(UserId(id), OrgId(org), "$id@rebels.example", name, role, createdAt = Instant.parse("2026-01-01T00:00:00Z"))
