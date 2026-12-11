// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox

import app.shootbox.adapters.inbound.http.Dependencies
import app.shootbox.adapters.inbound.http.HttpSettings
import app.shootbox.adapters.inbound.http.shootboxModule
import app.shootbox.adapters.outbound.persistence.DatabaseProbe
import app.shootbox.adapters.outbound.persistence.ExposedApiKeyRepository
import app.shootbox.adapters.outbound.persistence.ExposedAssetRepository
import app.shootbox.adapters.outbound.persistence.ExposedAuditLog
import app.shootbox.adapters.outbound.persistence.ExposedSessionRepository
import app.shootbox.adapters.outbound.persistence.ExposedShootRepository
import app.shootbox.adapters.outbound.persistence.ExposedUploadRepository
import app.shootbox.adapters.outbound.persistence.ExposedUserRepository
import app.shootbox.adapters.outbound.persistence.Persistence
import app.shootbox.adapters.outbound.security.Argon2idHasher
import app.shootbox.adapters.outbound.security.InMemoryRateLimiter
import app.shootbox.adapters.outbound.security.SecureIds
import app.shootbox.adapters.outbound.storage.LocalStorage
import app.shootbox.adapters.outbound.storage.StorageDirProbe
import app.shootbox.application.ApiKeyService
import app.shootbox.application.AssetService
import app.shootbox.application.AuthService
import app.shootbox.application.BootstrapOwner
import app.shootbox.application.CheckHealth
import app.shootbox.application.ShootService
import app.shootbox.application.UploadService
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
    val sessions = ExposedSessionRepository(persistence.db)
    val audit = ExposedAuditLog(persistence.db)
    val limiter =
        InMemoryRateLimiter(
            max = LOGIN_ATTEMPTS_PER_EMAIL,
            maxByPrefix = mapOf("login:ip:" to LOGIN_ATTEMPTS_PER_ADDRESS),
            window = LOGIN_WINDOW,
            clock = clock,
        )

    if (config.adminEmail != null && config.adminPassword != null) {
        val created =
            BootstrapOwner(users, hasher, ids, clock)
                .run(config.adminEmail, config.adminPassword, config.adminName, config.orgName)
        if (created) log.info("Created the first owner account for {}", config.adminEmail)
    } else if (users.count() == 0L) {
        log.warn("No users yet. Set SHOOTBOX_ADMIN_EMAIL and SHOOTBOX_ADMIN_PASSWORD to create the first owner.")
    }

    val sweeper: Timer =
        timer(name = "session-sweeper", daemon = true, initialDelay = HOUR_MS, period = HOUR_MS) {
            sessions.deleteExpired(clock.instant())
            limiter.sweep()
        }

    val shootRepo = ExposedShootRepository(persistence.db)
    val assetRepo = ExposedAssetRepository(persistence.db)
    val uploadRepo = ExposedUploadRepository(persistence.db)
    val storage = LocalStorage(config.dataDir.resolve("files"))
    val deps =
        Dependencies(
            health = CheckHealth(listOf(StorageDirProbe(config.dataDir), DatabaseProbe(persistence.dataSource))),
            auth = AuthService(users, sessions, hasher, limiter, ids, audit, clock),
            shoots = ShootService(shootRepo, audit, ids, clock, storage),
            uploads = UploadService(assetRepo, uploadRepo, shootRepo, storage, audit, ids, clock),
            assets = AssetService(assetRepo, shootRepo, storage, audit, ids, clock),
            apiKeys = ApiKeyService(ExposedApiKeyRepository(persistence.db), users, shootRepo, audit, ids, clock),
            version = object {}.javaClass.`package`?.implementationVersion ?: "dev",
            settings = HttpSettings(cookieSecure = config.cookieSecure, trustProxy = config.trustProxy),
        )
    val server = embeddedServer(Netty, port = config.port) { shootboxModule(deps) }
    Runtime.getRuntime().addShutdownHook(
        Thread {
            server.stop()
            sweeper.cancel()
            persistence.close()
        },
    )
    server.start(wait = true)
}
