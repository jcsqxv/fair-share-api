package com.devspace.fairshareapi.notifications.scheduler

import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.notifications.domain.NotificationType
import com.devspace.fairshareapi.notifications.domain.ResourceType
import com.devspace.fairshareapi.notifications.service.NotificationMessage
import com.devspace.fairshareapi.notifications.service.NotificationService
import com.devspace.fairshareapi.notifications.service.NotificationTexts
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import com.icegreen.greenmail.junit5.GreenMailExtension
import com.icegreen.greenmail.util.ServerSetupTest
import jakarta.mail.internet.MimeMessage
import jakarta.mail.internet.MimeMultipart
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.TestPropertySource
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant
import java.util.UUID

/** Real SMTP delivery to a local mail server: the right person, subject and body for each kind of notice. */
@TestPropertySource(
    properties = [
        "app.email.provider=smtp",
        "app.email.from=FairShare <no-reply@fairshare.test>",
        "spring.mail.host=localhost",
        "spring.mail.port=3025",
    ],
)
class SmtpEmailDeliveryIntegrationTest : ApiSecurityTestBase() {
    companion object {
        @JvmField
        @RegisterExtension
        val greenMail: GreenMailExtension = GreenMailExtension(ServerSetupTest.SMTP)
    }

    @Autowired
    private lateinit var notificationService: NotificationService

    @Autowired
    private lateinit var job: EmailOutboxJob

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    private lateinit var ama: TestUser
    private lateinit var kofi: TestUser
    private lateinit var group: Group

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        kofi = createUser("Kofi")
        group = createGroup(ama)
        // Earlier suites' emails go out on this run too; only Ama's count here
        job.run(Instant.now())
        greenMail.purgeEmailFromAllMailboxes()
    }

    @Test
    fun `five kinds of notice reach the person with their subject, body and links`() {
        val sent =
            listOf(
                Triple(
                    NotificationType.RECURRING_EXPENSE_PAUSED,
                    ResourceType.RECURRING_EXPENSE,
                    NotificationTexts.recurringExpensePaused("Rent", "The group is archived."),
                ),
                Triple(
                    NotificationType.SETTLEMENT_INITIATED,
                    ResourceType.SETTLEMENT,
                    NotificationTexts.settlementInitiated(kofi.id, 3000, "USD", "MOMO-123"),
                ),
                Triple(
                    NotificationType.SETTLEMENT_DISPUTED,
                    ResourceType.SETTLEMENT,
                    NotificationTexts.settlementDisputed(ama.id, 3000, "USD", "Not received"),
                ),
                Triple(NotificationType.MEMBER_REMOVED, ResourceType.MEMBER, NotificationTexts.memberRemoved(group.name)),
                Triple(
                    NotificationType.BALANCE_REMINDER,
                    ResourceType.GROUP,
                    NotificationMessage("You owe USD 30.00 in ${group.name}", "Settle up when you can."),
                ),
            ).map { (type, resourceType, message) ->
                val resourceId = UUID.randomUUID()
                transactionTemplate.executeWithoutResult {
                    notificationService.notify(
                        listOf(ama.id),
                        type,
                        message,
                        group.id,
                        resourceType,
                        resourceId,
                    )
                }
                // What Ama should read, with the name of whoever acted filled in
                message.shownAs(mapOf(kofi.id to "Kofi", ama.id to "Ama")[message.actorId])
            }

        job.run(Instant.now())

        val received = greenMail.receivedMessages.filter { it.allRecipients.single().toString() == ama.user.email }
        assertThat(received.map { it.subject }).containsExactlyInAnyOrderElementsOf(sent.map { it.title })
        sent.forEach { message ->
            val mail = received.single { it.subject == message.title }
            assertThat(mail.from.single().toString()).isEqualTo("FairShare <no-reply@fairshare.test>")
            val (text, html) = parts(mail)
            assertThat(text).contains(message.body ?: message.title, "http://localhost:3000/unsubscribe?token=")
            assertThat(html).contains("<a href=")
            assertThat(mail.getHeader("List-Unsubscribe").single()).startsWith("<http://localhost:8080/api/v1/email/unsubscribe?token=")
            assertThat(mail.getHeader("List-Unsubscribe-Post").single()).isEqualTo("List-Unsubscribe=One-Click")
        }
        assertThat(
            jdbcTemplate.queryForList("SELECT DISTINCT status FROM email_outbox WHERE user_id = ?", String::class.java, ama.id),
        ).containsExactly("SENT")
    }

    /** The plain-text and HTML alternatives of a multipart email, decoded. */
    private fun parts(mail: MimeMessage): Pair<String, String> {
        val all = mutableListOf<Pair<String, String>>()

        fun walk(content: Any) {
            if (content is MimeMultipart) {
                (0 until content.count).forEach { i ->
                    val part = content.getBodyPart(i)
                    val inner = part.content
                    if (inner is MimeMultipart) walk(inner) else all += part.contentType to inner.toString()
                }
            }
        }
        walk(mail.content)
        return all.first { it.first.startsWith("text/plain") }.second to all.first { it.first.startsWith("text/html") }.second
    }
}
