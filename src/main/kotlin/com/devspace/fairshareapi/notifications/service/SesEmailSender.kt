package com.devspace.fairshareapi.notifications.service

import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.stereotype.Component
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.sesv2.SesV2Client
import software.amazon.awssdk.services.sesv2.model.AccountSuspendedException
import software.amazon.awssdk.services.sesv2.model.Body
import software.amazon.awssdk.services.sesv2.model.Content
import software.amazon.awssdk.services.sesv2.model.Destination
import software.amazon.awssdk.services.sesv2.model.EmailContent
import software.amazon.awssdk.services.sesv2.model.MailFromDomainNotVerifiedException
import software.amazon.awssdk.services.sesv2.model.Message
import software.amazon.awssdk.services.sesv2.model.MessageHeader
import software.amazon.awssdk.services.sesv2.model.MessageRejectedException
import software.amazon.awssdk.services.sesv2.model.SendEmailRequest
import software.amazon.awssdk.services.sesv2.model.SesV2Exception
import software.amazon.awssdk.services.sesv2.model.BadRequestException as SesBadRequestException

/**
 * Sends through the Amazon SES v2 HTTP API, the production provider (FS-041): the AWS SDK is already
 * used for S3, so no new vendor. Credentials come from the default AWS chain (an IAM role, or
 * AWS_ACCESS_KEY_ID and AWS_SECRET_ACCESS_KEY).
 */
@Component
@ConditionalOnProperty(name = ["app.email.provider"], havingValue = "ses")
class SesEmailSender(
    private val ses: SesV2Client,
    @param:Value($$"${app.email.from}") private val from: String,
) : EmailSender {
    override fun send(email: EmailMessage) {
        val request =
            SendEmailRequest
                .builder()
                .fromEmailAddress(from)
                .destination(Destination.builder().toAddresses(email.to).build())
                .content(
                    EmailContent
                        .builder()
                        .simple(
                            Message
                                .builder()
                                .subject(utf8(email.subject))
                                .body(
                                    Body
                                        .builder()
                                        .text(utf8(email.text))
                                        .html(utf8(email.html))
                                        .build(),
                                ).headers(
                                    email.headers.map { (name, value) ->
                                        MessageHeader
                                            .builder()
                                            .name(name)
                                            .value(value)
                                            .build()
                                    },
                                ).build(),
                        ).build(),
                ).build()
        try {
            ses.sendEmail(request)
        } catch (ex: SesV2Exception) {
            // Refusals that will repeat; throttling, outages and paused sending are tried again
            val permanent =
                ex is MessageRejectedException ||
                    ex is MailFromDomainNotVerifiedException ||
                    ex is AccountSuspendedException ||
                    ex is SesBadRequestException
            throw if (permanent) {
                PermanentEmailFailure(
                    ex.awsErrorDetails()?.errorMessage() ?: ex.message ?: "SES refused the email",
                    ex,
                )
            } else {
                ex
            }
        }
    }

    private fun utf8(data: String): Content =
        Content
            .builder()
            .data(data)
            .charset("UTF-8")
            .build()
}

@Configuration
@ConditionalOnProperty(name = ["app.email.provider"], havingValue = "ses")
class SesConfig(
    @param:Value($$"${aws.ses.region}") private val region: String,
) {
    @Bean(destroyMethod = "close")
    fun sesV2Client(): SesV2Client =
        SesV2Client
            .builder()
            .region(Region.of(region))
            .credentialsProvider(DefaultCredentialsProvider.builder().build())
            .build()
}
