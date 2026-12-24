package com.devspace.fairshareapi.notifications.service

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.mail.javamail.JavaMailSender

/** `app.email.provider` picks exactly one sender (FS-041). */
class EmailProviderSelectionTest {
    private val runner =
        ApplicationContextRunner()
            .withUserConfiguration(
                LoggingEmailSender::class.java,
                SmtpEmailSender::class.java,
                SesEmailSender::class.java,
                SesConfig::class.java,
            ).withBean(JavaMailSender::class.java, { mock<JavaMailSender>() })
            .withPropertyValues("app.email.from=FairShare <no-reply@example.com>", "aws.ses.region=eu-west-1")

    @Test
    fun `nothing set means log only`() {
        runner.run { assertThat(it.getBeansOfType(EmailSender::class.java).values.single()).isInstanceOf(LoggingEmailSender::class.java) }
    }

    @Test
    fun `smtp and ses each pick their own sender`() {
        runner.withPropertyValues("app.email.provider=smtp").run {
            assertThat(it.getBeansOfType(EmailSender::class.java).values.single()).isInstanceOf(SmtpEmailSender::class.java)
        }
        runner.withPropertyValues("app.email.provider=ses").run {
            assertThat(it.getBeansOfType(EmailSender::class.java).values.single()).isInstanceOf(SesEmailSender::class.java)
        }
    }
}
