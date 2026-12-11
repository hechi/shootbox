// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox

import app.shootbox.adapters.inbound.http.Dependencies
import app.shootbox.adapters.inbound.http.HttpSettings
import app.shootbox.adapters.inbound.http.shootboxModule
import app.shootbox.adapters.outbound.jobs.WorkerLoop
import app.shootbox.adapters.outbound.media.CliMediaProcessor
import app.shootbox.adapters.outbound.persistence.DatabaseProbe
import app.shootbox.adapters.outbound.persistence.ExposedApiKeyRepository
import app.shootbox.adapters.outbound.persistence.ExposedAssetRepository
import app.shootbox.adapters.outbound.persistence.ExposedAuditLog
import app.shootbox.adapters.outbound.persistence.ExposedJobQueue
import app.shootbox.adapters.outbound.persistence.ExposedRenditionRepository
import app.shootbox.adapters.outbound.persistence.ExposedReviewRepository
import app.shootbox.adapters.outbound.persistence.ExposedSessionRepository
import app.shootbox.adapters.outbound.persistence.ExposedShareRepository
import app.shootbox.adapters.outbound.persistence.ExposedShootRepository
import app.shootbox.adapters.outbound.persistence.ExposedUploadRepository
import app.shootbox.adapters.outbound.persistence.ExposedUserRepository
import app.shootbox.adapters.outbound.persistence.Persistence
import app.shootbox.adapters.outbound.security.Argon2idHasher
import app.shootbox.adapters.outbound.security.HmacUrlSigner
import app.shootbox.adapters.outbound.security.InMemoryRateLimiter
import app.shootbox.adapters.outbound.security.SecureIds
import app.shootbox.adapters.outbound.storage.LocalStorage
import app.shootbox.adapters.outbound.storage.StorageDirProbe
import app.shootbox.application.ApiKeyService
import app.shootbox.application.AssetService
import app.shootbox.application.AuthService
import app.shootbox.application.BootstrapOwner
import app.shootbox.application.CheckHealth
import app.shootbox.application.GuestService
import app.shootbox.application.IdGenerator
import app.shootbox.application.MediaAccess
import app.shootbox.application.MediaProcessing
import app.shootbox.application.PasswordHasher
import app.shootbox.application.ReviewService
import app.shootbox.application.ShareService
import app.shootbox.application.ShootService
import app.shootbox.application.UploadService
import app.shootbox.application.UserRepository
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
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

private fun assemble(
    config: Config,
    persistence: Persistence,
    shared: Shared,
): Assembled {
    val (clock, ids, hasher, users) = shared
    val db = persistence.db
    val sessions = ExposedSessionRepository(db)
    val audit = ExposedAuditLog(db)
    val limiter =
        InMemoryRateLimiter(
            max = LOGIN_ATTEMPTS_PER_EMAIL,
            maxByPrefix = mapOf("login:ip:" to LOGIN_ATTEMPTS_PER_ADDRESS),
            window = LOGIN_WINDOW,
            clock = clock,
        )
    val shareLimiter = shareLimiter(clock)
    val shootRepo = ExposedShootRepository(db)
    val assetRepo = ExposedAssetRepository(db)
    val reviewRepo = ExposedReviewRepository(db)
    val shareRepo = ExposedShareRepository(db)
    val storage = LocalStorage(config.dataDir.resolve("files"))
    val renditionRepo = ExposedRenditionRepository(db)
    val processing =
        MediaProcessing(
            ExposedJobQueue(db),
            assetRepo,
            shootRepo,
            renditionRepo,
            CliMediaProcessor(storage),
            audit,
            ids,
            clock,
        )
    val worker = WorkerLoop(processing).also { it.start() }
    val shares = ShareService(shareRepo, shootRepo, hasher, ids, audit, clock)
    val guests = GuestService(shareRepo, shootRepo, hasher, shareLimiter, ids, audit, clock)
    val sweeper: Timer =
        timer(name = "session-sweeper", daemon = true, initialDelay = HOUR_MS, period = HOUR_MS) {
            sessions.deleteExpired(clock.instant())
            guests.sweep()
            limiter.sweep()
            shareLimiter.sweep()
        }
    val deps =
        Dependencies(
            health = CheckHealth(listOf(StorageDirProbe(config.dataDir), DatabaseProbe(persistence.dataSource))),
            auth = AuthService(users, sessions, hasher, limiter, ids, audit, clock),
            shoots = ShootService(shootRepo, audit, ids, clock, storage),
            uploads =
                UploadService(assetRepo, ExposedUploadRepository(db), shootRepo, storage, audit, ids, clock, {
                    processing.enqueue(it)
                    worker.wake()
                }),
            assets = AssetService(assetRepo, shootRepo, storage, audit, ids, clock, reviewRepo),
            media =
                MediaAccess(
                    assetRepo,
                    shootRepo,
                    renditionRepo,
                    storage,
                    HmacUrlSigner(signingKey(config)),
                    audit,
                    ids,
                    clock,
                ),
            reviews = ReviewService(reviewRepo, assetRepo, shootRepo, audit, ids, clock),
            shares = shares,
            guests = guests,
            storage = storage,
            apiKeys = ApiKeyService(ExposedApiKeyRepository(db), users, shootRepo, audit, ids, clock),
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

private fun shareLimiter(clock: Clock) =
    InMemoryRateLimiter(
        max = SHARE_PASSWORD_ATTEMPTS,
        maxByPrefix = mapOf("share:ip:" to SHARE_REQUESTS_PER_ADDRESS),
        window = LOGIN_WINDOW,
        clock = clock,
    )
