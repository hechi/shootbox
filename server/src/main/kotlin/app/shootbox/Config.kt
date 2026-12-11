// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox

import app.shootbox.adapters.outbound.persistence.DbConfig
import app.shootbox.adapters.outbound.persistence.Persistence
import java.nio.file.Path

/** Settings from environment variables. See the README for the list. */
data class Config(
    val port: Int,
    val dataDir: Path,
    val db: DbConfig,
    val cookieSecure: Boolean,
    val trustProxy: Boolean,
    val publicUrl: String?,
    val signingKey: String?,
    val adminEmail: String?,
    val adminPassword: String?,
    val adminName: String,
    val orgName: String,
) {
    companion object {
        fun from(env: Map<String, String>): Config {
            val dataDir = Path.of(env["SHOOTBOX_DATA_DIR"] ?: "data")
            val db =
                env["SHOOTBOX_DB_URL"]?.let { DbConfig(it, env["SHOOTBOX_DB_USER"], env["SHOOTBOX_DB_PASSWORD"]) }
                    ?: DbConfig(Persistence.sqliteUrl(dataDir.resolve("shootbox.db").toString()))
            return Config(
                port = env["SHOOTBOX_PORT"]?.toInt() ?: DEFAULT_PORT,
                dataDir = dataDir,
                db = db,
                cookieSecure = env["SHOOTBOX_COOKIE_SECURE"]?.toBooleanStrict() ?: true,
                trustProxy = env["SHOOTBOX_TRUST_PROXY"]?.toBooleanStrict() ?: false,
                publicUrl = env["SHOOTBOX_PUBLIC_URL"],
                signingKey = env["SHOOTBOX_SIGNING_KEY"],
                adminEmail = env["SHOOTBOX_ADMIN_EMAIL"],
                adminPassword = env["SHOOTBOX_ADMIN_PASSWORD"],
                adminName = env["SHOOTBOX_ADMIN_NAME"] ?: "Owner",
                orgName = env["SHOOTBOX_ORG_NAME"] ?: "My Studio",
            )
        }

        const val DEFAULT_PORT = 8080
    }
}
