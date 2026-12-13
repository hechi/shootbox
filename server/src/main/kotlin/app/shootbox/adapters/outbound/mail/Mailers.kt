// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.mail

import app.shootbox.application.Mail
import app.shootbox.application.MailSender
import jakarta.mail.Authenticator
import jakarta.mail.Message
import jakarta.mail.PasswordAuthentication
import jakarta.mail.Session
import jakarta.mail.Transport
import jakarta.mail.internet.InternetAddress
import jakarta.mail.internet.MimeMessage
import java.util.Date
import java.util.Properties

/** How the connection to the mail server is protected. */
enum class SmtpSecurity {
    /** Starts as plain text and must switch to TLS before anything is sent (port 587). */
    STARTTLS,

    /** TLS from the first byte (port 465). */
    SSL,

    /** Plain text. Only for a server on the same machine or network. */
    NONE,
}

data class SmtpSettings(
    val host: String,
    val port: Int,
    val security: SmtpSecurity,
    val from: String,
    val user: String?,
    val password: String?,
)

/** No mail server is set up: invitations are handed over by the inviter instead. */
object NoMail : MailSender {
    override val configured = false

    override fun send(mail: Mail) = error("No mail server is set up")
}

/** Sends mail through an SMTP server, with timeouts so a slow server cannot hold a request for long. */
class SmtpMailer(
    private val settings: SmtpSettings,
) : MailSender {
    override val configured = true

    override fun send(mail: Mail) {
        val session = Session.getInstance(properties(), authenticator())
        val message =
            MimeMessage(session).apply {
                setFrom(InternetAddress(settings.from, true))
                setRecipients(Message.RecipientType.TO, arrayOf(InternetAddress(mail.to, true)))
                // a name with a line break in it must not add headers
                setSubject(mail.subject.map { if (it.isISOControl()) ' ' else it }.joinToString(""), "UTF-8")
                setText(mail.body, "UTF-8")
                sentDate = Date()
            }
        Transport.send(message)
    }

    private fun authenticator() =
        settings.user?.let { user ->
            object : Authenticator() {
                override fun getPasswordAuthentication() = PasswordAuthentication(user, settings.password.orEmpty())
            }
        }

    private fun properties() =
        Properties().apply {
            put("mail.smtp.host", settings.host)
            put("mail.smtp.port", settings.port.toString())
            put("mail.smtp.connectiontimeout", TIMEOUT_MS)
            put("mail.smtp.timeout", TIMEOUT_MS)
            put("mail.smtp.writetimeout", TIMEOUT_MS)
            put("mail.smtp.ssl.checkserveridentity", "true")
            if (settings.user != null) put("mail.smtp.auth", "true")
            when (settings.security) {
                SmtpSecurity.STARTTLS -> {
                    put("mail.smtp.starttls.enable", "true")
                    put("mail.smtp.starttls.required", "true")
                }
                SmtpSecurity.SSL -> put("mail.smtp.ssl.enable", "true")
                SmtpSecurity.NONE -> Unit
            }
        }

    private companion object {
        const val TIMEOUT_MS = "10000"
    }
}
