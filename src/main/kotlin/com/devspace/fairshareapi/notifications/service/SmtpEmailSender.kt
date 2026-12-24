package com.devspace.fairshareapi.notifications.service

import jakarta.mail.SendFailedException
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.mail.MailException
import org.springframework.mail.MailParseException
import org.springframework.mail.MailPreparationException
import org.springframework.mail.javamail.JavaMailSender
import org.springframework.mail.javamail.MimeMessageHelper
import org.springframework.stereotype.Component

/** Sends over SMTP, configured by `spring.mail.*`; used locally with Mailpit (FS-041). */
@Component
@ConditionalOnProperty(name = ["app.email.provider"], havingValue = "smtp")
class SmtpEmailSender(
    private val mailSender: JavaMailSender,
    @param:Value($$"${app.email.from}") private val from: String,
) : EmailSender {
    override fun send(email: EmailMessage) {
        try {
            val mime = mailSender.createMimeMessage()
            MimeMessageHelper(mime, true, "UTF-8").apply {
                setFrom(from)
                setTo(email.to)
                setSubject(email.subject)
                setText(email.text, email.html)
            }
            email.headers.forEach { (name, value) -> mime.setHeader(name, value) }
            mailSender.send(mime)
        } catch (ex: MailException) {
            throw if (isPermanent(ex)) PermanentEmailFailure(ex.message ?: "Email refused", ex) else ex
        }
    }

    // A message that can't be built, or an address the server refused, fails the same way every time
    private fun isPermanent(ex: MailException): Boolean =
        ex is MailParseException ||
            ex is MailPreparationException ||
            generateSequence<Throwable>(ex) { it.cause }.any { it is SendFailedException && !it.invalidAddresses.isNullOrEmpty() }
}
