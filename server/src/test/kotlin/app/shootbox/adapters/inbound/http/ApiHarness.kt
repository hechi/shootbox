// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import app.shootbox.adapters.outbound.events.InMemoryLiveEvents
import app.shootbox.adapters.outbound.media.CliMediaProcessor
import app.shootbox.adapters.outbound.persistence.DbConfig
import app.shootbox.adapters.outbound.persistence.ExposedActivityRepository
import app.shootbox.adapters.outbound.persistence.ExposedAnnotationRepository
import app.shootbox.adapters.outbound.persistence.ExposedApiKeyRepository
import app.shootbox.adapters.outbound.persistence.ExposedAssetRepository
import app.shootbox.adapters.outbound.persistence.ExposedAuditLog
import app.shootbox.adapters.outbound.persistence.ExposedCollectionItemRepository
import app.shootbox.adapters.outbound.persistence.ExposedCollectionRepository
import app.shootbox.adapters.outbound.persistence.ExposedCommentRepository
import app.shootbox.adapters.outbound.persistence.ExposedInboxRepository
import app.shootbox.adapters.outbound.persistence.ExposedJobQueue
import app.shootbox.adapters.outbound.persistence.ExposedRenditionRepository
import app.shootbox.adapters.outbound.persistence.ExposedReviewRepository
import app.shootbox.adapters.outbound.persistence.ExposedRevisionRepository
import app.shootbox.adapters.outbound.persistence.ExposedSessionRepository
import app.shootbox.adapters.outbound.persistence.ExposedShareRepository
import app.shootbox.adapters.outbound.persistence.ExposedShootRepository
import app.shootbox.adapters.outbound.persistence.ExposedStorageUsageRepository
import app.shootbox.adapters.outbound.persistence.ExposedUploadRepository
import app.shootbox.adapters.outbound.persistence.ExposedUserRepository
import app.shootbox.adapters.outbound.persistence.Persistence
import app.shootbox.adapters.outbound.security.Argon2idHasher
import app.shootbox.adapters.outbound.security.HmacUrlSigner
import app.shootbox.adapters.outbound.security.InMemoryRateLimiter
import app.shootbox.adapters.outbound.security.SecureIds
import app.shootbox.adapters.outbound.storage.LocalStorage
import app.shootbox.application.ActivityService
import app.shootbox.application.AnnotationService
import app.shootbox.application.ApiKeyService
import app.shootbox.application.AssetService
import app.shootbox.application.AuthService
import app.shootbox.application.CheckHealth
import app.shootbox.application.CollectionService
import app.shootbox.application.CommentService
import app.shootbox.application.GuestService
import app.shootbox.application.InboxService
import app.shootbox.application.LiveService
import app.shootbox.application.MediaAccess
import app.shootbox.application.MediaProcessing
import app.shootbox.application.MutableClock
import app.shootbox.application.PublishingAuditLog
import app.shootbox.application.ReviewService
import app.shootbox.application.RevisionService
import app.shootbox.application.ShareService
import app.shootbox.application.ShootService
import app.shootbox.application.StorageUsageService
import app.shootbox.application.UploadLimits
import app.shootbox.application.UploadService
import app.shootbox.domain.OrgId
import app.shootbox.domain.Organization
import app.shootbox.domain.Role
import app.shootbox.domain.User
import app.shootbox.domain.UserId
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import java.time.Duration

/** A real SQLite database, real services and the real HTTP module. Only hashing is cheap, and time is controlled. */
class ApiHarness : AutoCloseable {
    val clock = MutableClock()
    private val file = Files.createTempFile("shootbox-api", ".db").also { it.toFile().deleteOnExit() }
    val persistence: Persistence = Persistence.connect(DbConfig(Persistence.sqliteUrl(file.toString())))
    private val hasher = Argon2idHasher(memoryKiB = 8, iterations = 1)
    private val ids = SecureIds()
    val users = ExposedUserRepository(persistence.db)
    private val sessions = ExposedSessionRepository(persistence.db)
    val liveEvents = InMemoryLiveEvents()
    val viewerRegistry =
        app.shootbox.adapters.outbound.events
            .InMemoryViewers()
    private val audit = PublishingAuditLog(ExposedAuditLog(persistence.db), liveEvents)
    val shareLimiter =
        InMemoryRateLimiter(
            max = 3,
            maxByPrefix = mapOf("share:ip:" to 100),
            window = Duration.ofMinutes(15),
            clock = clock,
        )
    val limiter =
        InMemoryRateLimiter(
            max = 5,
            maxByPrefix = mapOf("login:ip:" to 100),
            window = Duration.ofMinutes(15),
            clock = clock,
        )
    private val shootRepo = ExposedShootRepository(persistence.db)
    private val assetRepo = ExposedAssetRepository(persistence.db)
    private val reviewRepo = ExposedReviewRepository(persistence.db)
    private val commentRepo = ExposedCommentRepository(persistence.db)
    private val annotationRepo = ExposedAnnotationRepository(persistence.db)
    val commentLimiter = InMemoryRateLimiter(max = 5, window = Duration.ofMinutes(10), clock = clock)
    private val revisionRepo = ExposedRevisionRepository(persistence.db)
    private val activityRepo = ExposedActivityRepository(persistence.db)
    private val shareRepo = ExposedShareRepository(persistence.db)
    private val uploadRepo = ExposedUploadRepository(persistence.db)
    val filesDir = Files.createTempDirectory("shootbox-files")
    val storage = LocalStorage(filesDir)
    private val renditionRepo = ExposedRenditionRepository(persistence.db)
    private val signer = HmacUrlSigner("test-signing-key-test-signing-key!".toByteArray())
    val processing =
        MediaProcessing(
            ExposedJobQueue(persistence.db),
            assetRepo,
            revisionRepo,
            commentRepo,
            shootRepo,
            renditionRepo,
            CliMediaProcessor(storage),
            audit,
            ids,
            clock,
            maxAttempts = 3,
            backoff = Duration.ofMinutes(1),
        )

    /** Runs every queued job, moving the clock past retry delays like a real worker would over time. */
    fun drainJobs(rounds: Int = 4) {
        repeat(rounds) {
            while (processing.runNext()) Unit
            clock.advance(Duration.ofMinutes(10))
        }
    }

    private val uploadService =
        UploadService(
            assetRepo,
            uploadRepo,
            revisionRepo,
            shootRepo,
            storage,
            audit,
            ids,
            clock,
            onProcessing = processing::enqueue,
            limits = UploadLimits(partSize = PART_SIZE),
        )

    val brandingService =
        app.shootbox.application.BrandingService(
            app.shootbox.adapters.outbound.persistence
                .ExposedBrandingRepository(persistence.db),
            audit,
            ids,
            clock,
        )
    val lookRepo =
        app.shootbox.adapters.outbound.persistence
            .ExposedShootLookRepository(persistence.db)
    val memberRepo =
        app.shootbox.adapters.outbound.persistence
            .ExposedMemberRepository(persistence.db)
    val invitationRepo =
        app.shootbox.adapters.outbound.persistence
            .ExposedInvitationRepository(persistence.db)
    val teamInvitationRepo =
        app.shootbox.adapters.outbound.persistence
            .ExposedTeamInvitationRepository(persistence.db)

    /** Mail that is kept instead of sent. Set [RecordingMail.configured] to false to play a server without mail. */
    val mail = RecordingMail()
    val accountLimiter = InMemoryRateLimiter(max = 20, window = Duration.ofMinutes(15), clock = clock)
    val authService =
        AuthService(
            users,
            sessions,
            hasher,
            limiter,
            ids,
            audit,
            clock,
            shootsOf = { memberRepo.collaboratorShoots(it.id) },
        )
    private val shareService = ShareService(shareRepo, shootRepo, hasher, ids, audit, clock)
    private val claims =
        app.shootbox.application.GuestClaims(
            shareRepo,
            memberRepo,
            users,
            reviewRepo,
            commentRepo,
            annotationRepo,
            audit,
            ids,
            clock,
        )
    private val guestService =
        GuestService(
            shareRepo,
            shootRepo,
            hasher,
            shareLimiter,
            ids,
            audit,
            clock,
            studioNameOf = users::organizationName,
            brandingOf = brandingService::forOrg,
            shootLookOf = lookRepo::find,
            members = memberRepo,
        )
    val deps =
        Dependencies(
            health = CheckHealth(emptyList()),
            auth = authService,
            shoots =
                ShootService(
                    shootRepo,
                    audit,
                    ids,
                    clock,
                    storage,
                    app.shootbox.application.Presence(activityRepo, liveEvents, clock),
                ),
            uploads = uploadService,
            assets =
                AssetService(
                    assetRepo,
                    shootRepo,
                    storage,
                    audit,
                    ids,
                    clock,
                    reviewRepo,
                    commentRepo,
                    revisionRepo,
                ),
            media =
                MediaAccess(
                    assetRepo,
                    shootRepo,
                    revisionRepo,
                    renditionRepo,
                    storage,
                    signer,
                    audit,
                    ids,
                    clock,
                ),
            reviews = ReviewService(reviewRepo, assetRepo, shootRepo, audit, ids, clock, commentLimiter),
            comments =
                CommentService(
                    commentRepo,
                    assetRepo,
                    shootRepo,
                    revisionRepo,
                    audit,
                    ids,
                    clock,
                    commentLimiter,
                ),
            annotations =
                AnnotationService(
                    annotationRepo,
                    assetRepo,
                    shootRepo,
                    revisionRepo,
                    audit,
                    ids,
                    clock,
                    commentLimiter,
                ),
            activity = ActivityService(activityRepo, clock),
            inbox = InboxService(ExposedInboxRepository(persistence.db), audit, ids, clock),
            collections =
                CollectionService(
                    ExposedCollectionRepository(persistence.db),
                    ExposedCollectionItemRepository(persistence.db),
                    audit,
                    ids,
                    clock,
                ),
            live =
                LiveService(
                    activityRepo,
                    liveEvents,
                    assetRepo,
                    shootRepo,
                    Duration.ofMillis(300),
                    viewerRegistry,
                    clock,
                ),
            viewers = app.shootbox.application.ViewerService(viewerRegistry, assetRepo, shootRepo),
            storageUsage = StorageUsageService(ExposedStorageUsageRepository(persistence.db), STORAGE_QUOTA),
            revisions =
                RevisionService(
                    revisionRepo,
                    assetRepo,
                    shootRepo,
                    commentRepo,
                    uploadService,
                    audit,
                    ids,
                    clock,
                ),
            shares = shareService,
            guests = guestService,
            guestAccounts =
                app.shootbox.application.GuestAccountService(
                    guestService,
                    users,
                    authService,
                    claims,
                    hasher,
                    accountLimiter,
                    ids,
                    clock,
                ),
            members =
                app.shootbox.application.MembershipService(
                    memberRepo,
                    invitationRepo,
                    shootRepo,
                    users,
                    shareRepo,
                    shareService,
                    mail,
                    ids,
                    audit,
                    clock,
                    studioNameOf = users::organizationName,
                ),
            team =
                app.shootbox.application.TeamService(
                    users,
                    teamInvitationRepo,
                    mail,
                    ids,
                    audit,
                    clock,
                    studioNameOf = users::organizationName,
                ),
            teamInvitations =
                app.shootbox.application.TeamInvitationService(
                    users,
                    teamInvitationRepo,
                    authService,
                    hasher,
                    accountLimiter,
                    ids,
                    audit,
                    clock,
                    studioNameOf = users::organizationName,
                ),
            invitations =
                app.shootbox.application.InvitationService(
                    memberRepo,
                    invitationRepo,
                    shootRepo,
                    users,
                    shareRepo,
                    authService,
                    claims,
                    hasher,
                    accountLimiter,
                    ids,
                    audit,
                    clock,
                    studioNameOf = users::organizationName,
                ),
            branding = brandingService,
            looks =
                app.shootbox.application.ShootLookService(
                    shootRepo,
                    lookRepo,
                    audit,
                    ids,
                    clock,
                    brandingService::forOrg,
                    users::organizationName,
                ),
            appearance =
                app.shootbox.application.UserAppearanceService(
                    app.shootbox.adapters.outbound.persistence
                        .ExposedUserAppearanceRepository(persistence.db),
                    audit,
                    ids,
                    clock,
                ),
            organizationName = users::organizationName,
            storage = storage,
            apiKeys = ApiKeyService(ExposedApiKeyRepository(persistence.db), users, shootRepo, audit, ids, clock),
            version = "test",
            settings = HttpSettings(cookieSecure = true),
        )

    val org1 = OrgId("00000000-0000-4000-8000-000000000001")
    val org2 = OrgId("00000000-0000-4000-8000-000000000002")

    init {
        users.createOrganization(Organization(org1, "Rebel Photo", clock.now))
        users.createOrganization(Organization(org2, "Other Org", clock.now))
        addUser("han", "Han Solo", Role.OWNER, org1)
        addUser("rey", "Rey P.", Role.COLLABORATOR, org1)
        addUser("leia", "Leia O.", Role.CLIENT, org1)
        addUser("lando", "Lando C.", Role.OWNER, org2)
    }

    fun addUser(
        key: String,
        name: String,
        role: Role,
        org: OrgId,
    ) {
        users.create(
            User(
                UserId(
                    java.util.UUID
                        .nameUUIDFromBytes(key.toByteArray())
                        .toString(),
                ),
                org,
                "$key@rebels.example",
                name,
                role,
                createdAt = clock.now,
            ),
            hasher.hash(PASSWORD),
        )
    }

    override fun close() = persistence.close()

    fun depsWith(health: CheckHealth) =
        Dependencies(
            health,
            deps.auth,
            deps.shoots,
            deps.apiKeys,
            deps.uploads,
            deps.assets,
            deps.media,
            deps.reviews,
            deps.comments,
            deps.annotations,
            deps.revisions,
            deps.activity,
            deps.inbox,
            deps.collections,
            deps.live,
            deps.viewers,
            deps.storageUsage,
            deps.shares,
            deps.guests,
            deps.guestAccounts,
            deps.members,
            deps.invitations,
            deps.team,
            deps.teamInvitations,
            deps.branding,
            deps.looks,
            deps.appearance,
            deps.storage,
            "test",
            deps.settings,
            deps.organizationName,
        )

    companion object {
        const val PART_SIZE = 1024L
        const val STORAGE_QUOTA = 5_000_000L
        const val PASSWORD = "correct horse battery"
    }
}

class Api(
    private val client: HttpClient,
    val harness: ApiHarness,
) {
    fun harnessClient(): HttpClient = client

    var last: HttpResponse? = null
        private set

    suspend fun call(
        method: HttpMethod,
        path: String,
        body: String? = null,
        cookie: String? = null,
        headers: Map<String, String> = emptyMap(),
        bearer: String? = null,
    ): HttpResponse {
        val r =
            client.request("/v1$path") {
                this.method = method
                cookie?.let { header(HttpHeaders.Cookie, "$SESSION_COOKIE=$it") }
                bearer?.let { header(HttpHeaders.Authorization, "Bearer $it") }
                headers.forEach { (k, v) -> header(k, v) }
                if (body != null) {
                    contentType(ContentType.Application.Json)
                    setBody(body)
                }
            }
        last = r
        return r
    }

    suspend fun login(
        key: String,
        password: String = ApiHarness.PASSWORD,
        ip: String = "10.0.0.1",
    ): HttpResponse =
        call(
            HttpMethod.Post,
            "/auth/login",
            """{"email":"$key@rebels.example","password":"$password"}""",
            headers = mapOf("X-Test-Ip" to ip),
        )

    /** Signs in and returns the session token from the Set-Cookie header. */
    suspend fun token(key: String): String {
        val r = login(key)
        r.status.value shouldBe 200
        return r.headers[HttpHeaders.SetCookie]!!.substringAfter("$SESSION_COOKIE=").substringBefore(';')
    }

    /** Checks that the status is declared for the operation and the JSON body matches the schema. */
    suspend fun conforms(
        specPath: String,
        method: String,
        response: HttpResponse,
        schema: String?,
    ) {
        OpenApiContract.declares(specPath, method, response.status.value) shouldBe true
        if (schema != null) OpenApiContract.validate(schema, response.bodyAsText()).shouldBeEmpty()
    }
}

val json = Json { ignoreUnknownKeys = true }

fun JsonElement.str(vararg path: String): String? {
    var e: JsonElement = this
    for (p in path) e = e.jsonObject[p] ?: return null
    return e.jsonPrimitive.contentOrNullSafe()
}

private fun kotlinx.serialization.json.JsonPrimitive.contentOrNullSafe(): String? = if (isString) content else content

/** The color names in the list at [path], for example `labels("state", "labels")`. */
fun JsonElement.labels(vararg path: String): List<String> {
    var e: JsonElement = this
    for (p in path) e = e.jsonObject[p]!!
    return e.jsonArray.map { it.jsonPrimitive.content }
}

fun parse(text: String): JsonElement = json.parseToJsonElement(text)

fun JsonElement.items(): List<JsonElement> = jsonObject["items"]!!.jsonArray

fun apiTest(block: suspend Api.() -> Unit) {
    ApiHarness().use { h ->
        testApplication {
            application { shootboxModule(h.deps) }
            block(Api(createClient { followRedirects = false }, h))
        }
    }
}
