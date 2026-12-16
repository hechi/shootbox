// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox

import app.shootbox.adapters.inbound.http.Dependencies
import app.shootbox.adapters.inbound.http.HttpSettings
import app.shootbox.adapters.inbound.http.shootboxModule
import app.shootbox.adapters.outbound.events.InMemoryLiveEvents
import app.shootbox.adapters.outbound.events.InMemoryViewers
import app.shootbox.adapters.outbound.jobs.WorkerLoop
import app.shootbox.adapters.outbound.mail.NoMail
import app.shootbox.adapters.outbound.mail.SmtpMailer
import app.shootbox.adapters.outbound.media.CliMediaProcessor
import app.shootbox.adapters.outbound.persistence.DatabaseProbe
import app.shootbox.adapters.outbound.persistence.ExposedActivityRepository
import app.shootbox.adapters.outbound.persistence.ExposedAnnotationRepository
import app.shootbox.adapters.outbound.persistence.ExposedApiKeyRepository
import app.shootbox.adapters.outbound.persistence.ExposedAssetRepository
import app.shootbox.adapters.outbound.persistence.ExposedAuditLog
import app.shootbox.adapters.outbound.persistence.ExposedBrandingRepository
import app.shootbox.adapters.outbound.persistence.ExposedCollectionItemRepository
import app.shootbox.adapters.outbound.persistence.ExposedCollectionRepository
import app.shootbox.adapters.outbound.persistence.ExposedCommentRepository
import app.shootbox.adapters.outbound.persistence.ExposedInboxRepository
import app.shootbox.adapters.outbound.persistence.ExposedInvitationRepository
import app.shootbox.adapters.outbound.persistence.ExposedJobQueue
import app.shootbox.adapters.outbound.persistence.ExposedMemberRepository
import app.shootbox.adapters.outbound.persistence.ExposedRenditionRepository
import app.shootbox.adapters.outbound.persistence.ExposedReviewRepository
import app.shootbox.adapters.outbound.persistence.ExposedRevisionRepository
import app.shootbox.adapters.outbound.persistence.ExposedSessionRepository
import app.shootbox.adapters.outbound.persistence.ExposedShareRepository
import app.shootbox.adapters.outbound.persistence.ExposedShootLookRepository
import app.shootbox.adapters.outbound.persistence.ExposedShootRepository
import app.shootbox.adapters.outbound.persistence.ExposedStorageUsageRepository
import app.shootbox.adapters.outbound.persistence.ExposedTeamInvitationRepository
import app.shootbox.adapters.outbound.persistence.ExposedUploadRepository
import app.shootbox.adapters.outbound.persistence.ExposedUserAppearanceRepository
import app.shootbox.adapters.outbound.persistence.ExposedUserRepository
import app.shootbox.adapters.outbound.persistence.Persistence
import app.shootbox.adapters.outbound.security.Argon2idHasher
import app.shootbox.adapters.outbound.security.HmacUrlSigner
import app.shootbox.adapters.outbound.security.InMemoryRateLimiter
import app.shootbox.adapters.outbound.security.SecureIds
import app.shootbox.adapters.outbound.storage.LocalStorage
import app.shootbox.adapters.outbound.storage.StorageDirProbe
import app.shootbox.application.ActivityService
import app.shootbox.application.AnnotationService
import app.shootbox.application.ApiKeyService
import app.shootbox.application.AssetService
import app.shootbox.application.AuditLog
import app.shootbox.application.AuthService
import app.shootbox.application.BootstrapOwner
import app.shootbox.application.BrandingService
import app.shootbox.application.CheckHealth
import app.shootbox.application.CollectionService
import app.shootbox.application.CommentService
import app.shootbox.application.GuestAccountService
import app.shootbox.application.GuestClaims
import app.shootbox.application.GuestService
import app.shootbox.application.IdGenerator
import app.shootbox.application.InboxService
import app.shootbox.application.InvitationService
import app.shootbox.application.LiveService
import app.shootbox.application.MediaAccess
import app.shootbox.application.MediaProcessing
import app.shootbox.application.MembershipService
import app.shootbox.application.PasswordHasher
import app.shootbox.application.Presence
import app.shootbox.application.PublishingAuditLog
import app.shootbox.application.ReviewService
import app.shootbox.application.RevisionService
import app.shootbox.application.ShareService
import app.shootbox.application.ShootLookService
import app.shootbox.application.ShootService
import app.shootbox.application.StorageUsageService
import app.shootbox.application.TeamInvitationService
import app.shootbox.application.TeamService
import app.shootbox.application.UploadService
import app.shootbox.application.UserAppearanceService
import app.shootbox.application.UserRepository
import app.shootbox.application.ViewerService
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import org.jetbrains.exposed.v1.jdbc.Database
import org.slf4j.LoggerFactory
import java.nio.file.Files
import java.time.Clock
import java.time.Duration
import java.util.Timer
import kotlin.concurrent.timer

private val log = LoggerFactory.getLogger("app.shootbox")

private const val LOGIN_ATTEMPTS_PER_EMAIL = 5
private const val LOGIN_ATTEMPTS_PER_ADDRESS = 30
private val LOGIN_WINDOW = Duration.ofMinutes(15)
private const val SHARE_PASSWORD_ATTEMPTS = 5
private const val SHARE_REQUESTS_PER_ADDRESS = 120
private const val ACCOUNT_REQUESTS_PER_ADDRESS = 30
private const val GUEST_COMMENTS_PER_WINDOW = 30
private val COMMENT_WINDOW = Duration.ofMinutes(10)
private val HOUR_MS = Duration.ofHours(1).toMillis()

/** Composition root: the only place that wires adapters to ports. */
fun main() {
    val config = Config.from(System.getenv())
    Files.createDirectories(config.dataDir)
    val persistence = Persistence.connect(config.db)
    val clock = Clock.systemUTC()
    val ids = SecureIds()
    val hasher = Argon2idHasher()
    val users = ExposedUserRepository(persistence.db)
    bootstrapOwner(config, users, hasher, ids, clock)

    val app = assemble(config, persistence, Shared(clock, ids, hasher, users))
    val server = embeddedServer(Netty, port = config.port) { shootboxModule(app.deps) }
    Runtime.getRuntime().addShutdownHook(
        Thread {
            app.worker.close()
            server.stop()
            app.sweeper.cancel()
            persistence.close()
        },
    )
    server.start(wait = true)
}

private data class Shared(
    val clock: Clock,
    val ids: SecureIds,
    val hasher: Argon2idHasher,
    val users: ExposedUserRepository,
)

private class Assembled(
    val deps: Dependencies,
    val worker: WorkerLoop,
    val sweeper: Timer,
)

/** All repositories on one database. */
private class Repos(
    db: Database,
) {
    val sessions = ExposedSessionRepository(db)
    val audit = ExposedAuditLog(db)
    val shoots = ExposedShootRepository(db)
    val assets = ExposedAssetRepository(db)
    val reviews = ExposedReviewRepository(db)
    val comments = ExposedCommentRepository(db)
    val annotations = ExposedAnnotationRepository(db)
    val revisions = ExposedRevisionRepository(db)
    val shares = ExposedShareRepository(db)
    val uploads = ExposedUploadRepository(db)
    val renditions = ExposedRenditionRepository(db)
    val jobs = ExposedJobQueue(db)
    val activity = ExposedActivityRepository(db)
    val inbox = ExposedInboxRepository(db)
    val collections = ExposedCollectionRepository(db)
    val collectionItems = ExposedCollectionItemRepository(db)
    val storageUsage = ExposedStorageUsageRepository(db)
    val apiKeys = ExposedApiKeyRepository(db)
    val branding = ExposedBrandingRepository(db)
    val shootLooks = ExposedShootLookRepository(db)
    val userAppearance = ExposedUserAppearanceRepository(db)
    val members = ExposedMemberRepository(db)
    val invitations = ExposedInvitationRepository(db)
    val teamInvitations = ExposedTeamInvitationRepository(db)
}

/** Everything about who is who: accounts, links, guests becoming accounts, invitations, branding. */
private class People(
    val auth: AuthService,
    val shares: ShareService,
    val guests: GuestService,
    val guestAccounts: GuestAccountService,
    val members: MembershipService,
    val invitations: InvitationService,
    val team: TeamService,
    val teamInvitations: TeamInvitationService,
    val branding: BrandingService,
    val looks: ShootLookService,
    val appearance: UserAppearanceService,
)

private fun people(
    config: Config,
    r: Repos,
    shared: Shared,
    audit: AuditLog,
    limiters: Limiters,
): People {
    val (clock, ids, hasher, users) = shared
    val branding = BrandingService(r.branding, audit, ids, clock)
    val looks = ShootLookService(r.shoots, r.shootLooks, audit, ids, clock, branding::forOrg, users::organizationName)
    val appearance = UserAppearanceService(r.userAppearance, audit, ids, clock)
    val guests =
        GuestService(
            r.shares,
            r.shoots,
            hasher,
            limiters.share,
            ids,
            audit,
            clock,
            studioNameOf = users::organizationName,
            brandingOf = branding::forOrg,
            shootLookOf = looks::forShoot,
            members = r.members,
        )
    val auth =
        AuthService(users, r.sessions, hasher, limiters.login, ids, audit, clock, shootsOf = {
            r.members.collaboratorShoots(it.id)
        })
    val shares = ShareService(r.shares, r.shoots, hasher, ids, audit, clock)
    val claims = GuestClaims(r.shares, r.members, users, r.reviews, r.comments, r.annotations, audit, ids, clock)
    val mail = config.smtp?.let(::SmtpMailer) ?: NoMail
    return People(
        auth,
        shares,
        guests,
        GuestAccountService(guests, users, auth, claims, hasher, limiters.account, ids, clock),
        MembershipService(
            r.members,
            r.invitations,
            r.shoots,
            users,
            r.shares,
            shares,
            mail,
            ids,
            audit,
            clock,
            studioNameOf = users::organizationName,
        ),
        InvitationService(
            r.members,
            r.invitations,
            r.shoots,
            users,
            r.shares,
            auth,
            claims,
            hasher,
            limiters.account,
            ids,
            audit,
            clock,
            studioNameOf = users::organizationName,
        ),
        TeamService(users, r.teamInvitations, mail, ids, audit, clock, studioNameOf = users::organizationName),
        TeamInvitationService(
            users,
            r.teamInvitations,
            auth,
            hasher,
            limiters.account,
            ids,
            audit,
            clock,
            studioNameOf = users::organizationName,
        ),
        branding,
        looks,
        appearance,
    )
}

private fun assemble(
    config: Config,
    persistence: Persistence,
    shared: Shared,
): Assembled {
    val (clock, ids, hasher, users) = shared
    val r = Repos(persistence.db)
    val live = InMemoryLiveEvents()
    val audit = PublishingAuditLog(r.audit, live)
    val limiters = Limiters(clock)
    val storage = LocalStorage(config.dataDir.resolve("files"))
    val processing = mediaProcessing(r, storage, audit, ids, clock)
    val rebuilt = r.reviews.rebuildMissingSummaries()
    if (rebuilt > 0) log.info("Worked out the review summary of {} assets", rebuilt)
    val worker = WorkerLoop(processing).also { it.start() }
    val people = people(config, r, shared, audit, limiters)
    val guests = people.guests
    val sweeper: Timer =
        timer(name = "session-sweeper", daemon = true, initialDelay = HOUR_MS, period = HOUR_MS) {
            r.sessions.deleteExpired(clock.instant())
            guests.sweep()
            limiters.sweep()
        }
    val uploads =
        UploadService(r.assets, r.uploads, r.revisions, r.shoots, storage, audit, ids, clock, { asset, revision ->
            processing.enqueue(asset, revision)
            worker.wake()
        })
    val viewerRegistry = InMemoryViewers()
    val deps =
        Dependencies(
            health = CheckHealth(listOf(StorageDirProbe(config.dataDir), DatabaseProbe(persistence.dataSource))),
            auth = people.auth,
            shoots = ShootService(r.shoots, audit, ids, clock, storage, Presence(r.activity, live, clock)),
            uploads = uploads,
            assets = AssetService(r.assets, r.shoots, storage, audit, ids, clock, r.reviews, r.comments, r.revisions),
            media =
                MediaAccess(
                    r.assets,
                    r.shoots,
                    r.revisions,
                    r.renditions,
                    storage,
                    HmacUrlSigner(signingKey(config)),
                    audit,
                    ids,
                    clock,
                ),
            reviews = ReviewService(r.reviews, r.assets, r.shoots, audit, ids, clock, limiters.comment),
            comments = CommentService(r.comments, r.assets, r.shoots, r.revisions, audit, ids, clock, limiters.comment),
            annotations =
                AnnotationService(r.annotations, r.assets, r.shoots, r.revisions, audit, ids, clock, limiters.comment),
            revisions = RevisionService(r.revisions, r.assets, r.shoots, r.comments, uploads, audit, ids, clock),
            activity = ActivityService(r.activity, clock),
            inbox = InboxService(r.inbox, audit, ids, clock),
            collections = CollectionService(r.collections, r.collectionItems, audit, ids, clock),
            live = LiveService(r.activity, live, r.assets, r.shoots, viewers = viewerRegistry),
            viewers = ViewerService(viewerRegistry, r.assets, r.shoots),
            storageUsage = StorageUsageService(r.storageUsage, config.storageQuotaBytes),
            shares = people.shares,
            guests = people.guests,
            guestAccounts = people.guestAccounts,
            members = people.members,
            invitations = people.invitations,
            team = people.team,
            teamInvitations = people.teamInvitations,
            branding = people.branding,
            looks = people.looks,
            appearance = people.appearance,
            organizationName = users::organizationName,
            storage = storage,
            apiKeys = ApiKeyService(r.apiKeys, users, r.shoots, audit, ids, clock),
            version = object {}.javaClass.`package`?.implementationVersion ?: "dev",
            settings =
                HttpSettings(
                    cookieSecure = config.cookieSecure,
                    trustProxy = config.trustProxy,
                    publicUrl = config.publicUrl,
                ),
        )
    return Assembled(deps, worker, sweeper)
}

private fun mediaProcessing(
    r: Repos,
    storage: LocalStorage,
    audit: AuditLog,
    ids: IdGenerator,
    clock: Clock,
) = MediaProcessing(
    r.jobs,
    r.assets,
    r.revisions,
    r.comments,
    r.shoots,
    r.renditions,
    CliMediaProcessor(storage),
    audit,
    ids,
    clock,
)

/** The key that signs download links. From the environment, or generated once and kept in the data directory. */
private fun signingKey(config: Config): ByteArray {
    config.signingKey?.let { return it.toByteArray() }
    val file = config.dataDir.resolve("signing.key")
    if (Files.exists(file)) return Files.readString(file).trim().toByteArray()
    val key = SecureIds().newToken() + SecureIds().newToken()
    Files.writeString(file, key)
    runCatching {
        Files.setPosixFilePermissions(
            file,
            java.nio.file.attribute.PosixFilePermissions
                .fromString("rw-------"),
        )
    }
    return key.toByteArray()
}

private fun bootstrapOwner(
    config: Config,
    users: UserRepository,
    hasher: PasswordHasher,
    ids: IdGenerator,
    clock: Clock,
) {
    if (config.adminEmail != null && config.adminPassword != null) {
        val created =
            BootstrapOwner(users, hasher, ids, clock)
                .run(config.adminEmail, config.adminPassword, config.adminName, config.orgName)
        if (created) log.info("Created the first owner account for {}", config.adminEmail)
    } else if (users.count() == 0L) {
        log.warn("No users yet. Set SHOOTBOX_ADMIN_EMAIL and SHOOTBOX_ADMIN_PASSWORD to create the first owner.")
    }
}

/** The in-memory rate limiters. One instance serves one process. */
private class Limiters(
    clock: Clock,
) {
    val login =
        InMemoryRateLimiter(
            max = LOGIN_ATTEMPTS_PER_EMAIL,
            maxByPrefix = mapOf("login:ip:" to LOGIN_ATTEMPTS_PER_ADDRESS),
            window = LOGIN_WINDOW,
            clock = clock,
        )
    val share =
        InMemoryRateLimiter(
            max = SHARE_PASSWORD_ATTEMPTS,
            maxByPrefix = mapOf("share:ip:" to SHARE_REQUESTS_PER_ADDRESS),
            window = LOGIN_WINDOW,
            clock = clock,
        )
    val comment = InMemoryRateLimiter(max = GUEST_COMMENTS_PER_WINDOW, window = COMMENT_WINDOW, clock = clock)

    /** The pages of invitations and the making of accounts: per address, whatever the invitation. */
    val account = InMemoryRateLimiter(max = ACCOUNT_REQUESTS_PER_ADDRESS, window = LOGIN_WINDOW, clock = clock)

    fun sweep() {
        login.sweep()
        share.sweep()
        comment.sweep()
        account.sweep()
    }
}
