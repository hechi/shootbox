// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox

import app.shootbox.adapters.outbound.mail.SmtpSecurity
import app.shootbox.adapters.outbound.mail.SmtpSettings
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
    /** The most an organization may store, in bytes. Null means no limit. */
    val storageQuotaBytes: Long? = null,
    /** The mail server for invitations. Null: no mail, the inviter sends the link. */
    val smtp: SmtpSettings? = null,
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
                storageQuotaBytes = env["SHOOTBOX_STORAGE_QUOTA_GB"]?.toLong()?.times(BYTES_PER_GB),
                smtp = smtpFrom(env),
            )
        }

        /** `SHOOTBOX_SMTP_HOST` turns mail on; `SHOOTBOX_SMTP_FROM` is then required. */
        private fun smtpFrom(env: Map<String, String>): SmtpSettings? {
            val host = env["SHOOTBOX_SMTP_HOST"]?.takeIf { it.isNotBlank() } ?: return null
            val security =
                when (val raw = env["SHOOTBOX_SMTP_SECURITY"]?.lowercase() ?: "starttls") {
                    "starttls" -> SmtpSecurity.STARTTLS
                    "ssl" -> SmtpSecurity.SSL
                    "none" -> SmtpSecurity.NONE
                    else -> error("SHOOTBOX_SMTP_SECURITY must be starttls, ssl or none, not $raw")
                }
            return SmtpSettings(
                host = host,
                port =
                    env["SHOOTBOX_SMTP_PORT"]?.toInt() ?: if (security ==
                        SmtpSecurity.SSL
                    ) {
                        SMTP_SSL_PORT
                    } else {
                        SMTP_PORT
                    },
                security = security,
                from =
                    env["SHOOTBOX_SMTP_FROM"]?.takeIf { it.isNotBlank() }
                        ?: error("SHOOTBOX_SMTP_FROM is needed with SHOOTBOX_SMTP_HOST"),
                user = env["SHOOTBOX_SMTP_USER"]?.takeIf { it.isNotBlank() },
                password = env["SHOOTBOX_SMTP_PASSWORD"],
            )
        }

        const val DEFAULT_PORT = 8080
        private const val SMTP_PORT = 587
        private const val SMTP_SSL_PORT = 465
        private const val BYTES_PER_GB = 1_000_000_000L
    }
}
