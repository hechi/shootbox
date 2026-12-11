// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.persistence

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import org.flywaydb.core.Flyway
import org.jetbrains.exposed.v1.core.DatabaseConfig
import org.jetbrains.exposed.v1.jdbc.Database
import java.sql.Connection
import javax.sql.DataSource

/** Connection settings. SQLite is the default, MariaDB and PostgreSQL are fully supported. */
data class DbConfig(
    val url: String,
    val user: String? = null,
    val password: String? = null,
) {
    val kind: DbKind
        get() =
            when {
                url.startsWith("jdbc:sqlite:") -> DbKind.SQLITE
                url.startsWith("jdbc:mariadb:") || url.startsWith("jdbc:mysql:") -> DbKind.MARIADB
                url.startsWith("jdbc:postgresql:") -> DbKind.POSTGRESQL
                else -> error("Unsupported database URL: ${url.substringBefore('?')}")
            }
}

enum class DbKind { SQLITE, MARIADB, POSTGRESQL }

/** An open, migrated database. Close it on shutdown. */
class Persistence private constructor(
    val dataSource: DataSource,
    val config: DbConfig,
    val db: Database,
    val kind: DbKind,
    private val pool: HikariDataSource,
) : AutoCloseable {
    override fun close() = pool.close()

    companion object {
        private const val SQLITE_OPTIONS = "foreign_keys=on&journal_mode=WAL&busy_timeout=5000"
        private const val POOL_SIZE = 8

        fun sqliteUrl(path: String) = "jdbc:sqlite:$path?$SQLITE_OPTIONS"

        /** Connects and applies all Flyway migrations. */
        fun connect(config: DbConfig): Persistence {
            val kind = config.kind
            val hikari =
                HikariConfig().apply {
                    jdbcUrl = config.url
                    config.user?.let { username = it }
                    config.password?.let { password = it }
                    // SQLite allows one writer, so a small pool avoids lock contention.
                    maximumPoolSize = if (kind == DbKind.SQLITE) 1 else POOL_SIZE
                }
            val pool = HikariDataSource(hikari)
            Flyway
                .configure()
                .dataSource(pool)
                .locations("classpath:db/migration")
                .load()
                .migrate()
            val isolation =
                if (kind ==
                    DbKind.SQLITE
                ) {
                    Connection.TRANSACTION_SERIALIZABLE
                } else {
                    Connection.TRANSACTION_READ_COMMITTED
                }
            val db = Database.connect(pool, databaseConfig = DatabaseConfig { defaultIsolationLevel = isolation })
            return Persistence(pool, config, db, kind, pool)
        }
    }
}
