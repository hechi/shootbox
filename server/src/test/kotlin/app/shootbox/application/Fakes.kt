// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.Asset
import app.shootbox.domain.AssetId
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

class FakeApiKeys : ApiKeyRepository {
    val rows = mutableMapOf<String, Pair<ApiKey, String>>()

    override fun create(
        key: ApiKey,
        keyHash: String,
    ) {
        rows[key.id] = key to keyHash
    }

    override fun listActive(userId: UserId) =
        rows.values.map { it.first }.filter {
            it.userId == userId &&
                it.revokedAt == null
        }

    override fun findActiveByHash(keyHash: String) =
        rows.values
            .firstOrNull {
                it.second == keyHash &&
                    it.first.revokedAt == null
            }?.first

    override fun revoke(
        id: String,
        userId: UserId,
        at: Instant,
    ): Boolean {
        val (k, h) = rows[id] ?: return false
        if (k.userId != userId || k.revokedAt != null) return false
        rows[id] = k.copy(revokedAt = at) to h
        return true
    }

    override fun touch(
        id: String,
        at: Instant,
    ) {
        rows[id]?.let { (k, h) -> rows[id] = k.copy(lastUsedAt = at) to h }
    }
}

class InMemoryStorage : ObjectStorage {
    val files = linkedMapOf<String, ByteArray>()

    private fun sha(b: ByteArray) =
        java.security.MessageDigest
            .getInstance("SHA-256")
            .digest(b)
            .joinToString("") { "%02x".format(it) }

    override fun write(
        key: String,
        input: java.io.InputStream,
        maxBytes: Long,
    ): StoredBlob {
        val bytes = input.readNBytes((maxBytes + 1).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        if (bytes.size > maxBytes) throw ObjectStorage.TooLarge()
        files[key] = bytes
        return StoredBlob(bytes.size.toLong(), sha(bytes))
    }

    override fun concat(
        partKeys: List<String>,
        destKey: String,
    ): StoredBlob {
        val all = partKeys.map { files.getValue(it) }.fold(ByteArray(0)) { a, b -> a + b }
        files[destKey] = all
        return StoredBlob(all.size.toLong(), sha(all))
    }

    override fun open(key: String) = files.getValue(key).inputStream()

    override fun head(
        key: String,
        count: Int,
    ) = files.getValue(key).take(count).toByteArray()

    override fun delete(key: String) {
        files.remove(key)
    }

    override fun deletePrefix(prefix: String) {
        files.keys.removeAll { it == prefix || it.startsWith("$prefix/") }
    }
}

class FakeAssets : AssetRepository {
    val rows = linkedMapOf<AssetId, Asset>()
    var shootOrg = mutableMapOf<ShootId, OrgId>()

    override fun create(asset: Asset) {
        rows[asset.id] = asset
    }

    override fun find(
        shootId: ShootId,
        id: AssetId,
    ) = rows[id]?.takeIf { it.shootId == shootId }

    override fun findForOrg(
        orgId: OrgId,
        id: AssetId,
    ) = rows[id]?.takeIf { shootOrg[it.shootId] == orgId }

    override fun list(
        shootId: ShootId,
        filter: AssetFilter,
        after: AssetPageKey?,
        limit: Int,
    ) = AssetPage(rows.values.filter { it.shootId == shootId }.take(limit), null)

    override fun update(asset: Asset) {
        rows[asset.id] = asset
    }

    override fun delete(id: AssetId) {
        rows.remove(id)
    }
}

class FakeUploads : UploadRepository {
    val rows = mutableMapOf<String, Upload>()
    val partRows = mutableMapOf<String, MutableMap<Int, UploadPart>>()

    override fun create(upload: Upload) {
        rows[upload.id] = upload
    }

    override fun find(id: String) = rows[id]

    override fun setState(
        id: String,
        state: UploadState,
        at: Instant?,
    ) {
        rows[id] = rows.getValue(id).copy(state = state)
    }

    override fun savePart(
        uploadId: String,
        part: UploadPart,
    ) {
        partRows.getOrPut(uploadId) { mutableMapOf() }[part.number] = part
    }

    override fun parts(uploadId: String) = partRows[uploadId]?.values?.toList().orEmpty()
}
