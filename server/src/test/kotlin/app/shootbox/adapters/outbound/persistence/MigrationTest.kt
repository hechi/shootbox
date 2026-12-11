// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.persistence

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.shouldBe
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.sql.SQLException

class MigrationTest {
    private val expectedTables =
        listOf(
            "organizations",
            "users",
            "sessions",
            "api_keys",
            "shoots",
            "assets",
            "review_states",
            "audit_log",
        )

    private fun Persistence.tables(): List<String> =
        dataSource.connection.use { c ->
            c.metaData.getTables(c.catalog, null, "%", arrayOf("TABLE")).use { rs ->
                generateSequence { if (rs.next()) rs.getString("TABLE_NAME").lowercase() else null }.toList()
            }
        }

    private fun Persistence.exec(sql: String) = dataSource.connection.use { it.createStatement().execute(sql) }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `V1 creates all core tables`(kind: DbKind) {
        Databases.fresh(kind).use { it.tables() shouldContainAll expectedTables }
    }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `migrating twice is a no-op and history records version 1`(kind: DbKind) {
        Databases.fresh(kind).use { p ->
            val again = Persistence.connect(p.config)
            again.use { _ ->
                p.dataSource.connection.use { c ->
                    c
                        .createStatement()
                        .executeQuery(
                            "SELECT COUNT(*) FROM flyway_schema_history WHERE version = '1'",
                        ).use { rs ->
                            rs.next()
                            rs.getInt(1) shouldBe 1
                        }
                }
            }
        }
    }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `foreign keys are enforced`(kind: DbKind) {
        Databases.fresh(kind).use { p ->
            shouldThrow<SQLException> {
                p.exec(
                    "INSERT INTO users (id, org_id, email, display_name, role, locale, disabled, created_at) " +
                        "VALUES ('u1', 'missing-org', 'a@b.example', 'A', 'owner', 'en', false, 1)",
                )
            }
        }
    }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `email is unique`(kind: DbKind) {
        Databases.fresh(kind).use { p ->
            p.exec("INSERT INTO organizations (id, name, created_at) VALUES ('o1', 'Org', 1)")
            val insert =
                "INSERT INTO users (id, org_id, email, display_name, role, locale, disabled, created_at) " +
                    "VALUES ('%s', 'o1', 'dup@b.example', 'A', 'owner', 'en', false, 1)"
            p.exec(insert.format("u1"))
            shouldThrow<SQLException> { p.exec(insert.format("u2")) }
        }
    }
}
