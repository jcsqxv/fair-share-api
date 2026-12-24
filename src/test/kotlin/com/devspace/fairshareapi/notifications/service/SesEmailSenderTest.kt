package com.devspace.fairshareapi.notifications.service

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import software.amazon.awssdk.services.sesv2.SesV2Client
import software.amazon.awssdk.services.sesv2.model.MessageRejectedException
import software.amazon.awssdk.services.sesv2.model.SendEmailRequest
import software.amazon.awssdk.services.sesv2.model.TooManyRequestsException

/** Amazon SES, the production email provider (FS-041). */
class SesEmailSenderTest {
    private val ses = mock<SesV2Client>()
    private val sender = SesEmailSender(ses, from = "FairShare <no-reply@example.com>")
    private val email =
        EmailMessage(
            to = "ama@example.com",
            subject = "Kofi paid you USD 30.00",
            text = "Confirm it",
            html = "<p>Confirm it</p>",
            headers = mapOf("List-Unsubscribe-Post" to "List-Unsubscribe=One-Click"),
        )

    @Test
    fun `sends the text and HTML parts with the headers, from the configured address`() {
        sender.send(email)

        val request = argumentCaptor<SendEmailRequest>().also { verify(ses).sendEmail(it.capture()) }.firstValue
        assertThat(request.fromEmailAddress()).isEqualTo("FairShare <no-reply@example.com>")
        assertThat(request.destination().toAddresses()).containsExactly("ama@example.com")
        val message = request.content().simple()
        assertThat(message.subject().data()).isEqualTo("Kofi paid you USD 30.00")
        assertThat(message.body().text().data()).isEqualTo("Confirm it")
        assertThat(message.body().html().data()).isEqualTo("<p>Confirm it</p>")
        assertThat(message.headers().map { it.name() to it.value() })
            .containsExactly("List-Unsubscribe-Post" to "List-Unsubscribe=One-Click")
    }

    @Test
    fun `a rejected message is a permanent failure`() {
        doThrow(
            MessageRejectedException.builder().message("Email address is not verified.").build(),
        ).whenever(ses).sendEmail(any<SendEmailRequest>())

        val failure = assertThrows<PermanentEmailFailure> { sender.send(email) }
        assertThat(failure.message).contains("Email address is not verified.")
    }

    @Test
    fun `throttling is left to be tried again`() {
        doThrow(TooManyRequestsException.builder().message("Slow down").build()).whenever(ses).sendEmail(any<SendEmailRequest>())

        assertThrows<TooManyRequestsException> { sender.send(email) }
    }
}
