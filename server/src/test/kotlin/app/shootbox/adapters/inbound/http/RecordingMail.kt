// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import app.shootbox.application.Mail
import app.shootbox.application.MailSender

/** Keeps what would be sent, and can play a mail server that is down. */
class RecordingMail : MailSender {
    override var configured = true
    var failing = false
    val sent = mutableListOf<Mail>()

    override fun send(mail: Mail) {
        if (failing) error("connection refused")
        sent += mail
    }
}
