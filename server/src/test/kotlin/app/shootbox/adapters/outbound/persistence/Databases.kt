// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.persistence

import org.flywaydb.core.Flyway
import org.testcontainers.mariadb.MariaDBContainer
import org.testcontainers.postgresql.PostgreSQLContainer
import java.nio.file.Files

/** Test fixture: a clean, migrated database of each supported kind. Containers start once per JVM. */
object Databases {
    private val maria: MariaDBContainer by lazy { MariaDBContainer("mariadb:11.4").also { it.start() } }
    private val postgres: PostgreSQLContainer by lazy { PostgreSQLContainer("postgres:17-alpine").also { it.start() } }

    private fun config(kind: DbKind): DbConfig =
        when (kind) {
            DbKind.SQLITE -> {
                val file = Files.createTempFile("shootbox-test", ".db")
                file.toFile().deleteOnExit()
                DbConfig(Persistence.sqliteUrl(file.toString()))
            }
            DbKind.MARIADB -> DbConfig(maria.jdbcUrl, maria.username, maria.password)
            DbKind.POSTGRESQL -> DbConfig(postgres.jdbcUrl, postgres.username, postgres.password)
        }

    /** Wipes the database and returns its settings, without migrating. For tests of one migration. */
    fun wiped(kind: DbKind): DbConfig {
        val cfg = config(kind)
        Flyway
            .configure()
            .dataSource(cfg.url, cfg.user, cfg.password)
            .cleanDisabled(false)
            .load()
            .clean()
        return cfg
    }

    /** Wipes the database (containers are shared), then migrates and connects. */
    fun fresh(kind: DbKind): Persistence {
        val cfg = config(kind)
        Flyway
            .configure()
            .dataSource(cfg.url, cfg.user, cfg.password)
            .cleanDisabled(false)
            .load()
            .clean()
        return Persistence.connect(cfg)
    }
}
