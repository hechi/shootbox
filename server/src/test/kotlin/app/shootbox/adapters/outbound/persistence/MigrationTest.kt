// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.persistence

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.shouldBe
import org.flywaydb.core.Flyway
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.sql.DriverManager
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

    private fun migrate(
        cfg: DbConfig,
        target: String?,
    ) = Flyway
        .configure()
        .dataSource(cfg.url, cfg.user, cfg.password)
        .locations("classpath:db/migration")
        .also { if (target != null) it.target(target) }
        .load()
        .migrate()

    private fun seedAssets(
        cfg: DbConfig,
        assets: Map<String, Pair<String, String?>>,
    ) = DriverManager.getConnection(cfg.url, cfg.user, cfg.password).use { c ->
        c.createStatement().use { st ->
            st.execute("INSERT INTO organizations (id, name, created_at) VALUES ('o1', 'Org', 1)")
            st.execute(
                "INSERT INTO shoots (id, org_id, name, mode, status, tools, tags, created_at, updated_at) " +
                    "VALUES ('s1', 'o1', 'S', 'collaboration', 'draft', '{}', '[]', 1, 1)",
            )
            assets.forEach { (id, v) ->
                val (state, key) = v
                st.execute(
                    "INSERT INTO assets (id, shoot_id, kind, filename, state, mime_type, size, width, height, " +
                        "current_revision, created_at, original_key, sha256) " +
                        "VALUES ('$id', 's1', 'photo', '$id.jpg', '$state', " +
                        "'image/jpeg', 123, 600, 400, 1, 5, ${key?.let {
                            "'$it'"
                        } ?: "NULL"}, ${key?.let { "'abc'" } ?: "NULL"})",
                )
            }
        }
    }

    private fun java.sql.Statement.rows(sql: String): List<List<Any?>> =
        executeQuery(sql).use { rs ->
            val n = rs.metaData.columnCount
            generateSequence { if (rs.next()) (1..n).map { rs.getObject(it) } else null }.toList()
        }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `V6 gives every asset with a file its revision 1 and keeps the data`(kind: DbKind) {
        val cfg = Databases.wiped(kind)
        migrate(cfg, "5")
        seedAssets(
            cfg,
            mapOf(
                "a-ready" to ("ready" to "originals/s1/a-ready/1"),
                "a-processing" to ("processing" to "originals/s1/a-processing/1"),
                "a-failed" to ("failed" to "originals/s1/a-failed/1"),
                "a-uploading" to ("uploading" to null),
            ),
        )
        migrate(cfg, null)
        DriverManager.getConnection(cfg.url, cfg.user, cfg.password).use { c ->
            c.createStatement().use { st ->
                val rows =
                    st.rows(
                        "SELECT asset_id, state, filename, original_key, mime_type, created_by, resolves " +
                            "FROM revisions ORDER BY asset_id",
                    )
                rows.map { it[0] to it[1] } shouldBe
                    listOf("a-failed" to "failed", "a-processing" to "processing", "a-ready" to "ready")
                rows.last() shouldBe
                    listOf("a-ready", "ready", "a-ready.jpg", "originals/s1/a-ready/1", "image/jpeg", "system", "[]")
                st
                    .rows(
                        "SELECT revision, size, width, approved, visible_to_client FROM revisions WHERE asset_id = 'a-ready'",
                    ).single()
                    .map { it.toString() }
                    .let { it[0] to it[1] } shouldBe ("1" to "123")
                for (table in listOf("uploads", "jobs")) {
                    st
                        .rows("SELECT COUNT(*) FROM $table WHERE revision <> 1")
                        .single()
                        .single()
                        .toString() shouldBe "0"
                }
                // V10 gave the shoot the oldest file that is ready as its cover
                st.rows("SELECT cover_asset_id FROM shoots WHERE id = 's1'").single().single() shouldBe "a-ready"
                st
                    .rows(
                        "SELECT COUNT(*) FROM comments WHERE resolved_in_revision IS NOT NULL",
                    ).single()
                    .single()
                    .toString() shouldBe
                    "0"
            }
        }
    }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `V18 turns the single color label into a set of bits and keeps every other mark`(kind: DbKind) {
        val cfg = Databases.wiped(kind)
        migrate(cfg, "17")
        val colors = listOf("red" to 1, "yellow" to 2, "green" to 4, "blue" to 8, "purple" to 16, null to 0)
        seedAssets(cfg, colors.associate { (c, _) -> "a-${c ?: "none"}" to ("ready" to "originals/s1/a/1") })
        DriverManager.getConnection(cfg.url, cfg.user, cfg.password).use { c ->
            c.createStatement().use { st ->
                colors.forEach { (color, _) ->
                    val id = "a-${color ?: "none"}"
                    val label = color?.let { "'$it'" } ?: "NULL"
                    st.execute(
                        "INSERT INTO review_states (asset_id, actor_id, stars, label, flag, liked, version, " +
                            "updated_at, updated_by) VALUES ('$id', 'team', 4, $label, 'yes', true, 3, 7, 'Han Solo')",
                    )
                    st.execute(
                        "INSERT INTO review_summary (asset_id, stars, rated_by, stars_sum, average_x100, label, " +
                            "flag, likes, updated_at, updated_by) VALUES ('$id', 4, 0, 0, 0, $label, 'yes', 1, 7, 'x')",
                    )
                }
            }
        }

        migrate(cfg, null)

        DriverManager.getConnection(cfg.url, cfg.user, cfg.password).use { c ->
            c.createStatement().use { st ->
                val expected = colors.map { (color, bits) -> "a-${color ?: "none"}" to bits }.sortedBy { it.first }
                for (table in listOf("review_states", "review_summary")) {
                    st
                        .rows("SELECT asset_id, labels FROM $table ORDER BY asset_id")
                        .map { it[0] as String to (it[1] as Number).toInt() } shouldBe expected
                }
                // nothing else was touched
                st.rows("SELECT stars, flag, liked, version FROM review_states WHERE asset_id = 'a-red'").single().let {
                    (it[0] as Number).toInt() shouldBe 4
                    it[1] shouldBe "yes"
                    (it[3] as Number).toInt() shouldBe 3
                }
            }
        }
    }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `V19 gives existing assets no caption and an empty tag list`(kind: DbKind) {
        val cfg = Databases.wiped(kind)
        migrate(cfg, "18")
        seedAssets(cfg, mapOf("a-one" to ("ready" to "originals/s1/a/1"), "a-two" to ("processing" to null)))

        migrate(cfg, null)

        DriverManager.getConnection(cfg.url, cfg.user, cfg.password).use { c ->
            c.createStatement().use { st ->
                st.rows("SELECT id, caption, tags, filename FROM assets ORDER BY id") shouldBe
                    listOf(listOf("a-one", null, "[]", "a-one.jpg"), listOf("a-two", null, "[]", "a-two.jpg"))
                // new rows may leave both out, and may hold a caption and tags
                st.execute(
                    "INSERT INTO assets (id, shoot_id, kind, filename, state, current_revision, created_at) " +
                        "VALUES ('a-three', 's1', 'photo', 'c.jpg', 'ready', 1, 5)",
                )
                st.execute("""UPDATE assets SET caption = 'Hello', tags = '["a","b"]' WHERE id = 'a-one'""")
                st.rows("SELECT tags, caption FROM assets WHERE id = 'a-three'").single() shouldBe listOf("[]", null)
                st.rows("SELECT tags, caption FROM assets WHERE id = 'a-one'").single() shouldBe
                    listOf("""["a","b"]""", "Hello")
            }
        }
    }

    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `V20 names the links that exist by their role and gives them the mode of their shoot`(kind: DbKind) {
        val cfg = Databases.wiped(kind)
        migrate(cfg, "19")
        seedAssets(cfg, emptyMap())
        DriverManager.getConnection(cfg.url, cfg.user, cfg.password).use { c ->
            c.createStatement().use { st ->
                st.execute(
                    "INSERT INTO shoots (id, org_id, name, mode, status, tools, tags, created_at, updated_at) " +
                        "VALUES ('s2', 'o1', 'P', 'presentation', 'presenting', '{}', '[]', 1, 1)",
                )
                for ((id, shoot, role) in listOf(Triple("l1", "s1", "client"), Triple("l2", "s2", "collaborator"))) {
                    st.execute(
                        "INSERT INTO share_links (id, shoot_id, token, role, permissions, watermark, use_branding, " +
                            "notify, created_at, created_by) VALUES ('$id', '$shoot', 'tok-$id', '$role', '{}', " +
                            "FALSE, TRUE, TRUE, 1, 'u1')",
                    )
                }
            }
        }

        migrate(cfg, null)

        DriverManager.getConnection(cfg.url, cfg.user, cfg.password).use { c ->
            c.createStatement().use { st ->
                st.rows("SELECT id, label, mode FROM share_links ORDER BY id") shouldBe
                    listOf(listOf("l1", "Client link", "collaboration"), listOf("l2", "Team link", "presentation"))
            }
        }
    }
}
