package com.devspace.fairshareapi.notifications.service

import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component

/** One email, ready to send: plain text and HTML alternatives, plus extra headers such as List-Unsubscribe. */
data class EmailMessage(
    val to: String,
    val subject: String,
    val text: String,
    val html: String,
    val headers: Map<String, String> = emptyMap(),
)

/**
 * Delivers one email, throwing if it can't. Throws [PermanentEmailFailure] when trying again can't help,
 * such as a refused address; anything else is tried again later. `app.email.provider` picks the
 * provider: `ses` in production, `smtp` locally (Mailpit), `log` (the default) sends nothing.
 */
fun interface EmailSender {
    fun send(email: EmailMessage)
}

/** A send that would fail the same way every time, so the outbox gives it up at once. */
class PermanentEmailFailure(
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)

/** Sends nothing, and logs neither the address nor the subject, which can hold an expense's title. */
@Component
@ConditionalOnProperty(name = ["app.email.provider"], havingValue = "log", matchIfMissing = true)
class LoggingEmailSender : EmailSender {
    private val logger = LoggerFactory.getLogger(this::class.java)

    override fun send(email: EmailMessage) {
        logger.info("Email provider is 'log'; an email was not sent")
    }
}
