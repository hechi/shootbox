// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox

import app.shootbox.adapters.outbound.mail.SmtpSecurity
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class ConfigTest {
    @Test
    fun `without a mail host there is no mail`() {
        Config.from(emptyMap()).smtp shouldBe null
        Config.from(mapOf("SHOOTBOX_SMTP_HOST" to "  ")).smtp shouldBe null
    }

    @Test
    fun `a mail host with a sender turns mail on, with the usual port for how it is protected`() {
        val env =
            mapOf("SHOOTBOX_SMTP_HOST" to "mail.example.org", "SHOOTBOX_SMTP_FROM" to "ShootBox <box@example.org>")
        Config.from(env).smtp!!.let {
            it.host shouldBe "mail.example.org"
            it.port shouldBe 587
            it.security shouldBe SmtpSecurity.STARTTLS
            it.from shouldBe "ShootBox <box@example.org>"
            it.user shouldBe null
        }
        Config.from(env + ("SHOOTBOX_SMTP_SECURITY" to "ssl")).smtp!!.let {
            it.port shouldBe 465
            it.security shouldBe SmtpSecurity.SSL
        }
        Config
            .from(
                env +
                    mapOf(
                        "SHOOTBOX_SMTP_SECURITY" to "NONE",
                        "SHOOTBOX_SMTP_PORT" to "2525",
                        "SHOOTBOX_SMTP_USER" to "u",
                        "SHOOTBOX_SMTP_PASSWORD" to "p",
                    ),
            ).smtp!!
            .let {
                it.port shouldBe 2525
                it.security shouldBe SmtpSecurity.NONE
                it.user shouldBe "u"
                it.password shouldBe "p"
            }
    }

    @Test
    fun `a mail host without a sender, or with a protection nobody knows, stops the start`() {
        shouldThrow<IllegalStateException> { Config.from(mapOf("SHOOTBOX_SMTP_HOST" to "mail.example.org")) }
        shouldThrow<IllegalStateException> {
            Config.from(
                mapOf(
                    "SHOOTBOX_SMTP_HOST" to "h",
                    "SHOOTBOX_SMTP_FROM" to "a@b.c",
                    "SHOOTBOX_SMTP_SECURITY" to "maybe",
                ),
            )
        }
    }
}
