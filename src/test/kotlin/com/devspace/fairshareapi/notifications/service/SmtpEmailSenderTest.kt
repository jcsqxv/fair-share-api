package com.devspace.fairshareapi.notifications.service

import jakarta.mail.Address
import jakarta.mail.SendFailedException
import jakarta.mail.Session
import jakarta.mail.internet.InternetAddress
import jakarta.mail.internet.MimeMessage
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.any
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.springframework.mail.MailSendException
import org.springframework.mail.javamail.JavaMailSender
import java.util.Properties

/** SMTP, used locally with Mailpit: which failures are worth trying again (FS-041). */
class SmtpEmailSenderTest {
    private val mailSender = mock<JavaMailSender>()
    private val sender = SmtpEmailSender(mailSender, from = "FairShare <no-reply@example.com>")
    private val email = EmailMessage(to = "ama@example.com", subject = "Subject", text = "Text", html = "<p>Text</p>")

    init {
        whenever(mailSender.createMimeMessage()).thenReturn(MimeMessage(Session.getInstance(Properties())))
    }

    @Test
    fun `an address the server refuses is a permanent failure`() {
        val refused =
            SendFailedException("550 No such user", null, emptyArray(), emptyArray(), arrayOf<Address>(InternetAddress("ama@example.com")))
        doThrow(MailSendException("Failed messages", refused)).whenever(mailSender).send(any<MimeMessage>())

        assertThrows<PermanentEmailFailure> { sender.send(email) }
    }

    @Test
    fun `a server that can't be reached is tried again`() {
        doThrow(MailSendException("Couldn't connect to host")).whenever(mailSender).send(any<MimeMessage>())

        assertThrows<MailSendException> { sender.send(email) }
    }
}
