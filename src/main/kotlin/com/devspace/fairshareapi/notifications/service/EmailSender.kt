package com.devspace.fairshareapi.notifications.service

import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

data class EmailMessage(
    val to: String,
    val subject: String,
    val body: String,
)

/** Delivers one email, throwing if it can't (FS-039). The real provider comes with FS-041. */
fun interface EmailSender {
    fun send(email: EmailMessage)
}

/** Until an email provider is set up, emails are only logged, without the address. */
@Component
class LoggingEmailSender : EmailSender {
    private val logger = LoggerFactory.getLogger(this::class.java)

    override fun send(email: EmailMessage) {
        logger.info("No email provider yet; not sending \"{}\"", email.subject)
    }
}
