// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.Annotation
import app.shootbox.domain.Asset
import app.shootbox.domain.AssetId
import app.shootbox.domain.ClientFeedback
import app.shootbox.domain.Comment
import app.shootbox.domain.OrgId
import app.shootbox.domain.Organization
import app.shootbox.domain.Pick
import app.shootbox.domain.ReviewRollup
import app.shootbox.domain.ReviewState
import app.shootbox.domain.Revision
import app.shootbox.domain.RevisionState
import app.shootbox.domain.Role
import app.shootbox.domain.Shoot
import app.shootbox.domain.ShootId
import app.shootbox.domain.Stars
import app.shootbox.domain.TEAM_ACTOR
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

    override fun organizationName(id: OrgId) = orgs.firstOrNull { it.id == id }?.name

    override fun create(
        user: User,
        passwordHash: String?,
    ) {
        users[user.id] = Credentials(user, passwordHash)
    }

    override fun update(user: User) {
        users[user.id]?.let { users[user.id] = it.copy(user = user) }
    }

    override fun findByIds(ids: Collection<UserId>) = ids.mapNotNull { id -> users[id]?.user }.associateBy { it.id }

    override fun listTeam(
        orgId: OrgId,
        includeDisabled: Boolean,
    ) = users.values
        .map { it.user }
        .filter { it.orgId == orgId && it.role != Role.CLIENT && !it.scoped && (includeDisabled || !it.disabled) }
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

    override fun orgOf(id: ShootId) = rows[id]?.orgId

    override fun setCoverIfMissing(
        id: ShootId,
        assetId: AssetId,
    ) {
        rows[id]?.takeIf { it.coverAssetId == null }?.let { rows[id] = it.copy(coverAssetId = assetId.value) }
    }

    override fun counts(
        orgId: OrgId,
        ids: Set<String>?,
    ) = ShootCounts(rows.values.count { it.orgId == orgId && (ids == null || it.id.value in ids) })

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
    private val maxByPrefix: Map<String, Int> = emptyMap(),
) : RateLimiter {
    private val counts = mutableMapOf<String, Int>()

    override fun tryAcquire(key: String): Boolean {
        val c = (counts[key] ?: 0) + 1
        counts[key] = c
        return c <= (maxByPrefix.entries.firstOrNull { key.startsWith(it.key) }?.value ?: max)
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

    override fun open(
        key: String,
        offset: Long,
    ) = files.getValue(key).inputStream().also { it.skip(offset) }

    override fun size(key: String) = files.getValue(key).size.toLong()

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

    override fun findByFilename(
        shootId: ShootId,
        filename: String,
    ) = rows.values.filter { it.shootId == shootId && it.filename.equals(filename, ignoreCase = true) }

    override fun findById(id: AssetId) = rows[id]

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

    override fun counts(
        shootId: ShootId,
        reviewActor: String,
        readyOnly: Boolean,
    ) = AssetCounts(
        rows.values.count {
            it.shootId == shootId
        },
        0,
        emptyMap(),
        emptyMap(),
        0,
        0,
        0,
    )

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

class FakeRenditions : RenditionRepository {
    val rows = mutableMapOf<Triple<AssetId, Int, RenditionKind>, Rendition>()

    override fun replace(
        assetId: AssetId,
        revision: Int,
        renditions: List<Rendition>,
        at: Instant,
    ) {
        rows.keys.removeAll { it.first == assetId && it.second == revision }
        renditions.forEach { rows[Triple(assetId, revision, it.kind)] = it }
    }

    override fun list(
        assetId: AssetId,
        revision: Int,
    ) = rows.filterKeys { it.first == assetId && it.second == revision }.values.toList()

    override fun find(
        assetId: AssetId,
        revision: Int,
        kind: RenditionKind,
    ) = rows[Triple(assetId, revision, kind)]
}

class FakeJobs : JobQueue {
    data class Row(
        val id: String,
        val assetId: AssetId,
        var state: String,
        var attempts: Int,
        var runAfter: Instant,
        var error: String? = null,
        val revision: Int = 1,
    )

    val rows = mutableListOf<Row>()

    override fun enqueue(
        assetId: AssetId,
        at: Instant,
        revision: Int,
    ) {
        rows += Row("job-${rows.size + 1}", assetId, "queued", 0, at, revision = revision)
    }

    override fun claimNext(now: Instant): Job? {
        val r = rows.firstOrNull { it.state == "queued" && !it.runAfter.isAfter(now) } ?: return null
        r.state = "running"
        return Job(r.id, r.assetId, r.attempts, r.revision)
    }

    override fun complete(
        id: String,
        at: Instant,
    ) {
        rows.first { it.id == id }.state = "done"
    }

    override fun retry(
        id: String,
        error: String,
        runAfter: Instant,
        at: Instant,
    ) {
        rows.first { it.id == id }.apply {
            state = "queued"
            attempts++
            this.runAfter = runAfter
            this.error = error
        }
    }

    override fun fail(
        id: String,
        error: String,
        at: Instant,
    ) {
        rows.first { it.id == id }.apply {
            state = "failed"
            this.error = error
        }
    }

    override fun recoverRunning(at: Instant): Int =
        rows
            .filter {
                it.state == "running"
            }.onEach { it.state = "queued" }
            .size
}

class FakeProcessor : MediaProcessor {
    var failWith: Exception? = null
    var calls = 0

    override fun process(asset: Asset): MediaResult {
        calls++
        failWith?.let { throw it }
        val r =
            Rendition(
                asset.id,
                asset.currentRevision,
                RenditionKind.THUMB,
                "renditions/x/${asset.id.value}/1/thumb.jpg",
                400,
                267,
                "image/jpeg",
                10,
                "sRGB",
            )
        return MediaResult(1200, 800, null, "sRGB", listOf(r))
    }
}

class FakeReviews(
    private val assets: FakeAssets,
) : ReviewRepository {
    val rows = linkedMapOf<Pair<AssetId, String>, ReviewRecord>()

    /** Runs just before every [save], to let a test play a second writer. */
    var beforeSave: (() -> Unit)? = null

    override fun find(
        assetId: AssetId,
        actor: String,
    ) = rows[assetId to actor]

    override fun findMany(
        assetIds: Collection<AssetId>,
        actor: String,
    ) = assetIds.mapNotNull { id -> rows[id to actor]?.let { id to it } }.toMap()

    override fun save(
        actor: String,
        record: ReviewRecord,
        expectedVersion: Long,
    ): Boolean {
        beforeSave?.invoke()
        if ((rows[record.assetId to actor]?.state?.version ?: 0L) != expectedVersion) return false
        rows[record.assetId to actor] = record
        return true
    }

    private fun pickOf(r: ReviewRecord) = Pick(r.state, r.updatedAt ?: Instant.EPOCH, r.updatedBy.orEmpty())

    private fun rollupOf(assetId: AssetId): ReviewRollup? {
        val mine = rows.filterKeys { it.first == assetId }
        if (mine.isEmpty()) return null
        val team =
            mine.entries
                .firstOrNull { it.key.second == TEAM_ACTOR }
                ?.value
                ?.let(::pickOf)
        return ReviewRollup.of(team, mine.filterKeys { it.second != TEAM_ACTOR }.values.map(::pickOf))
    }

    override fun changedSince(
        shootId: ShootId,
        sinceMs: Long?,
        filter: ReviewPullFilter,
    ) = rows.keys
        .map { it.first }
        .distinct()
        .filter { assets.rows[it]?.shootId == shootId }
        .mapNotNull { id -> rollupOf(id)?.let { id to it } }
        .filter { (_, r) -> sinceMs == null || r.updatedAt!!.toEpochMilli() >= sinceMs }
        .filter { (_, r) ->
            (filter.minStars == null || r.stars >= filter.minStars) &&
                (filter.labels == null || r.labels.any { it in filter.labels }) &&
                (filter.flag == null || r.flag == filter.flag)
        }.sortedWith(compareBy({ it.second.updatedAt }, { it.first.value }))
        .map { (id, r) ->
            val version = rows[id to TEAM_ACTOR]?.state?.version ?: 0L
            val record =
                ReviewRecord(
                    id,
                    ReviewState(Stars(r.stars), r.labels, r.flag, r.likes > 0, version),
                    r.updatedAt,
                    r.updatedBy,
                )
            ReviewDeltaRow(record, assets.rows.getValue(id).filename, assets.rows.getValue(id).sha256)
        }

    override fun rollups(assetIds: Collection<AssetId>) =
        assetIds
            .mapNotNull { id ->
                rollupOf(id)?.let {
                    id to it
                }
            }.toMap()

    override fun picks(assetId: AssetId) =
        rows
            .filterKeys { it.first == assetId }
            .map { (k, r) -> ReviewPick(k.second, r) }
            .sortedByDescending { it.record.updatedAt }

    var clients: List<ReviewClient> = emptyList()

    override fun clientMarks(shootId: ShootId) = ClientMarks(0, emptyList())

    override fun clientFeedback(
        assetIds: Collection<AssetId>,
        actor: String?,
    ) = assetIds
        .mapNotNull { id ->
            val states =
                rows
                    .filterKeys { it.first == id && it.second != TEAM_ACTOR && (actor == null || it.second == actor) }
                    .values
                    .map { it.state }
            if (states.isEmpty()) null else id to ClientFeedback.of(states)
        }.toMap()

    override fun clientsOf(
        shootId: ShootId,
        now: Instant,
    ) = clients

    override fun rebuildMissingSummaries() = 0

    override fun moveActor(
        from: String,
        to: String,
    ): Int {
        val mine = rows.keys.filter { it.second == from }
        mine.forEach { key ->
            val record = rows.remove(key)!!
            val other = rows[key.first to to]
            if (other == null ||
                (record.updatedAt ?: java.time.Instant.EPOCH) > (other.updatedAt ?: java.time.Instant.EPOCH)
            ) {
                rows[key.first to to] = record
            }
        }
        return mine.size
    }
}

class FakeShares : ShareRepository {
    val links = linkedMapOf<String, ShareLink>()
    val sessions = linkedMapOf<String, GuestSession>()

    override fun create(link: ShareLink) {
        links[link.id] = link
    }

    override fun find(id: String) = links[id]

    override fun findByToken(token: String) = links.values.firstOrNull { it.token == token }

    override fun listForShoot(shootId: ShootId) =
        links.values
            .filter {
                it.shootId == shootId
            }.sortedByDescending { it.createdAt }

    override fun update(link: ShareLink) {
        links[link.id] = link
    }

    override fun createSession(session: GuestSession) {
        sessions[session.tokenHash] = session
    }

    override fun findSession(tokenHash: String) = sessions[tokenHash]

    override fun findSessionById(id: String) = sessions.values.firstOrNull { it.id == id }

    override fun listSessions(
        shootId: ShootId,
        now: Instant,
    ) = sessions.values
        .filter { s ->
            s.expiresAt.isAfter(now) && links[s.shareId]?.shootId == shootId
        }.sortedBy { it.createdAt }

    override fun countSessions(shareIds: Collection<String>): Map<String, Int> =
        sessions.values
            .filter { it.shareId in shareIds }
            .groupingBy { it.shareId }
            .eachCount()

    override fun renameSession(
        id: String,
        displayName: String,
    ) {
        sessions.entries.firstOrNull { it.value.id == id }?.let {
            sessions[it.key] = it.value.copy(displayName = displayName)
        }
    }

    override fun bindSession(
        id: String,
        userId: String,
    ) {
        sessions.entries.firstOrNull { it.value.id == id }?.let { sessions[it.key] = it.value.copy(userId = userId) }
    }

    override fun deleteSession(id: String) {
        sessions.values.removeIf { it.id == id }
    }

    override fun deleteExpiredSessions(now: Instant) =
        sessions.values
            .filter {
                !it.expiresAt.isAfter(now)
            }.also { l -> l.forEach { sessions.remove(it.tokenHash) } }
            .size
}

class FakeComments : CommentRepository {
    val rows = linkedMapOf<String, Comment>()

    override fun create(comment: Comment) {
        rows[comment.id] = comment
    }

    override fun find(id: String) = rows[id]

    override fun listForAsset(assetId: AssetId) =
        rows.values.filter { it.assetId == assetId }.sortedWith(compareBy({ it.createdAt }, { it.id }))

    override fun update(comment: Comment) {
        rows[comment.id] = comment
    }

    override fun delete(id: String) {
        rows.remove(id)
    }

    override fun countForAsset(assetId: AssetId) = rows.values.count { it.assetId == assetId }

    override fun resolveByRevision(
        ids: Collection<String>,
        assetId: AssetId,
        revision: Int,
    ): Int {
        val open = rows.values.filter { it.id in ids && it.assetId == assetId && !it.resolved }
        open.forEach { rows[it.id] = it.copy(resolved = true, resolvedInRevision = revision) }
        return open.size
    }

    override fun countByAssets(assetIds: Collection<AssetId>) =
        assetIds.associateWith { countForAsset(it) }.filterValues { it > 0 }

    override fun moveAuthor(
        from: String,
        to: String,
    ): Int {
        val mine = rows.values.filter { it.author.id == from }
        mine.forEach { rows[it.id] = it.copy(author = it.author.copy(id = to)) }
        return mine.size
    }
}

class FakeAnnotations : AnnotationRepository {
    val rows = linkedMapOf<String, Annotation>()

    override fun create(annotation: Annotation) {
        rows[annotation.id] = annotation
    }

    override fun find(id: String) = rows[id]

    override fun listForAsset(assetId: AssetId) =
        rows.values.filter { it.assetId == assetId }.sortedWith(compareBy({ it.createdAt }, { it.id }))

    override fun delete(id: String) {
        rows.remove(id)
    }

    override fun countForAsset(assetId: AssetId) = rows.values.count { it.assetId == assetId }

    override fun moveAuthor(
        from: String,
        to: String,
    ): Int {
        val mine = rows.values.filter { it.author.id == from }
        mine.forEach { rows[it.id] = it.copy(author = it.author.copy(id = to)) }
        return mine.size
    }
}

class FakeRevisions : RevisionRepository {
    val rows = linkedMapOf<Pair<AssetId, Int>, Revision>()

    override fun create(revision: Revision): Boolean {
        val key = revision.assetId to revision.number
        if (key in rows) return false
        rows[key] = revision
        return true
    }

    override fun find(
        assetId: AssetId,
        number: Int,
    ) = rows[assetId to number]

    override fun listForAsset(assetId: AssetId) = rows.values.filter { it.assetId == assetId }.sortedBy { it.number }

    override fun update(revision: Revision) {
        rows[revision.assetId to revision.number] = revision
    }

    override fun delete(
        assetId: AssetId,
        number: Int,
    ) {
        rows.remove(assetId to number)
    }

    override fun latestVisible(assetIds: Collection<AssetId>) =
        assetIds
            .mapNotNull { id ->
                listForAsset(
                    id,
                ).filter { it.visibleToClient && it.state == RevisionState.READY }.maxByOrNull { it.number }?.let {
                    id to
                        it
                }
            }.toMap()
}

/** A revision row as the upload flow leaves it after the original arrived. */
fun firstRevisionOf(
    asset: Asset,
    state: RevisionState = RevisionState.PROCESSING,
) = Revision(
    asset.id,
    1,
    null,
    null,
    asset.filename,
    state,
    false,
    null,
    null,
    "Han Solo",
    asset.createdAt,
    true,
    false,
    emptyList(),
    asset.originalKey,
    asset.mimeType,
    asset.size,
    asset.sha256,
    asset.width,
    asset.height,
    asset.durationMs,
    asset.colorProfile,
)

class FakeActivity : ActivityRepository {
    val rows = mutableListOf<Pair<OrgId, ActivityRow>>()
    val reads = mutableMapOf<String, Instant>()
    var queries = 0

    fun add(
        org: OrgId,
        row: ActivityRow,
    ) {
        rows += org to row
    }

    override fun events(query: ActivityQuery): List<ActivityRow> {
        queries++
        return rows
            .filter { (org, _) -> org == query.orgId }
            .map { it.second }
            .filter { it.action in query.actions }
            .filter { query.shootIds == null || it.shootId in query.shootIds }
            .filter { query.kinds == null || it.actorKind in query.kinds }
            .filter { query.actorId == null || it.actorId == query.actorId }
            .filter { query.exceptActorId == null || it.actorId != query.exceptActorId }
            .filter { query.since == null || it.at.isAfter(query.since) }
            .filter {
                query.after == null ||
                    it.at.isBefore(query.after.at) ||
                    (it.at == query.after.at && it.id < query.after.id)
            }.sortedWith(compareByDescending<ActivityRow> { it.at }.thenByDescending { it.id })
            .take(query.limit)
    }

    override fun shootsWith(query: ActivityQuery) =
        events(query.copy(limit = Int.MAX_VALUE)).mapNotNull { it.shootId }.toSet().also { queries-- }

    override fun find(
        orgId: OrgId,
        id: String,
    ) = rows.firstOrNull { it.first == orgId && it.second.id == id }?.second

    override fun readAt(readerId: String) = reads[readerId]

    override fun markRead(
        readerId: String,
        at: Instant,
    ) {
        reads[readerId] = at
    }
}
