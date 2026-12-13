// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.mail

import app.shootbox.application.Mail
import com.icegreen.greenmail.util.GreenMail
import com.icegreen.greenmail.util.ServerSetupTest
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class SmtpMailerTest {
    private lateinit var server: GreenMail

    @BeforeEach
    fun start() {
        server = GreenMail(ServerSetupTest.SMTP.dynamicPort()).also { it.start() }
    }

    @AfterEach
    fun stop() = server.stop()

    private fun mailer(
        user: String? = null,
        password: String? = null,
        port: Int = server.smtp.port,
    ) = SmtpMailer(
        SmtpSettings("127.0.0.1", port, SmtpSecurity.NONE, "ShootBox <shootbox@example.org>", user, password),
    )

    @Test
    fun `a message reaches the server with its sender, receiver, subject and text`() {
        mailer().send(
            Mail("pat@example.org", "Han Solo invited you to Zażółć 🙂", "Open the link.\nIt works for 14 days."),
        )
        val got = server.receivedMessages.single()
        got.subject shouldBe "Han Solo invited you to Zażółć 🙂"
        got.allRecipients.single().toString() shouldBe "pat@example.org"
        got.from.single().toString() shouldBe "ShootBox <shootbox@example.org>"
        (got.content as String).trim().replace("\r\n", "\n") shouldBe "Open the link.\nIt works for 14 days."
        got.getHeader("Content-Type").single() shouldBe "text/plain; charset=UTF-8"
    }

    @Test
    fun `a line break in the subject cannot add a header`() {
        mailer().send(Mail("pat@example.org", "Hello\r\nBcc: spy@example.org", "Text"))
        val got = server.receivedMessages.single()
        got.subject shouldBe "Hello  Bcc: spy@example.org"
        got.getHeader("Bcc") shouldBe null
        got.allRecipients.size shouldBe 1
    }

    @Test
    fun `an address that is not an address is refused before anything is sent`() {
        shouldThrow<Exception> { mailer().send(Mail("pat@example.org, spy@example.org", "Hi", "Text")) }
        shouldThrow<Exception> { mailer().send(Mail("not an address", "Hi", "Text")) }
        server.receivedMessages.size shouldBe 0
    }

    @Test
    fun `a server that is not there is an error, not a hang`() {
        val started = System.nanoTime()
        shouldThrow<Exception> { mailer(port = 1).send(Mail("pat@example.org", "Hi", "Text")) }
        val seconds = (System.nanoTime() - started) / NANOS_PER_SECOND
        (seconds < MAX_WAIT_SECONDS) shouldBe true
    }

    @Test
    fun `it signs in when it has a user`() {
        server.setUser("shootbox@example.org", "shootbox", "secret-password")
        mailer("shootbox", "secret-password").send(Mail("pat@example.org", "Hi", "Text"))
        server.receivedMessages.size shouldBe 1
    }

    @Test
    fun `no mail server means not configured`() {
        NoMail.configured shouldBe false
        SmtpMailer(SmtpSettings("h", 25, SmtpSecurity.NONE, "a@b.c", null, null)).configured shouldBe true
        shouldThrow<IllegalStateException> { NoMail.send(Mail("a@b.c", "s", "b")) }
    }

    private companion object {
        const val NANOS_PER_SECOND = 1_000_000_000L
        const val MAX_WAIT_SECONDS = 15L
    }
}
