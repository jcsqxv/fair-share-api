package com.devspace.fairshareapi.notifications.service

import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.notifications.domain.NotificationType
import com.devspace.fairshareapi.notifications.domain.ResourceType
import com.devspace.fairshareapi.notifications.scheduler.EmailOutboxJob
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.any
import org.mockito.kotlin.argThat
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.patch
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant
import java.util.UUID

/** People can turn off activity emails and balance-reminder emails (FS-041); turned-off emails are never sent. */
class EmailPreferencesIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var notificationService: NotificationService

    @Autowired
    private lateinit var job: EmailOutboxJob

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    @MockitoBean
    private lateinit var emailSender: EmailSender

    private lateinit var ama: TestUser
    private lateinit var kofi: TestUser
    private lateinit var group: Group

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        kofi = createUser("Kofi")
        group = createGroup(ama, kofi)
    }

    @Test
    fun `both kinds of email are on until the person turns them off`() {
        account(ama).andExpect {
            status { isOk() }
            jsonPath("$.activityEmails") { value(true) }
            jsonPath("$.reminderEmails") { value(true) }
        }

        update(ama, """{"activityEmails": false}""").andExpect {
            status { isOk() }
            jsonPath("$.activityEmails") { value(false) }
            jsonPath("$.reminderEmails") { value(true) }
        }
        update(ama, """{"reminderEmails": false, "activityEmails": true}""").andExpect {
            jsonPath("$.activityEmails") { value(true) }
            jsonPath("$.reminderEmails") { value(false) }
        }
        account(ama).andExpect {
            jsonPath("$.activityEmails") { value(true) }
            jsonPath("$.reminderEmails") { value(false) }
        }
    }

    @Test
    fun `an activity email is not queued for someone who turned activity emails off`() {
        update(kofi, """{"activityEmails": false}""").andExpect { status { isOk() } }
        val resourceId = UUID.randomUUID()

        notify(NotificationType.EXPENSE_ADDED, resourceId)

        assertThat(queuedFor(resourceId)).containsExactly(ama.id)
        // The in-app notification still arrives
        assertThat(
            jdbcTemplate.queryForObject("SELECT count(*) FROM notifications WHERE resource_id = ?", Int::class.java, resourceId),
        ).isEqualTo(2)
    }

    @Test
    fun `turning reminders off stops only reminder emails`() {
        update(kofi, """{"reminderEmails": false}""").andExpect { status { isOk() } }
        val reminder = UUID.randomUUID()
        val activity = UUID.randomUUID()

        notify(NotificationType.BALANCE_REMINDER, reminder)
        notify(NotificationType.EXPENSE_ADDED, activity)

        assertThat(queuedFor(reminder)).containsExactly(ama.id)
        assertThat(queuedFor(activity)).containsExactlyInAnyOrder(ama.id, kofi.id)
    }

    @Test
    fun `an email queued before the person turned emails off is skipped, not sent`() {
        val resourceId = UUID.randomUUID()
        notify(NotificationType.EXPENSE_ADDED, resourceId)
        update(kofi, """{"activityEmails": false}""").andExpect { status { isOk() } }

        job.run(Instant.now())

        verify(emailSender, never()).send(argThat { to == kofi.user.email })
        verify(emailSender).send(argThat { to == ama.user.email })
        val statuses =
            jdbcTemplate
                .queryForList("SELECT user_id, status, sent_at FROM email_outbox WHERE resource_id = ?", resourceId)
                .associate { it["user_id"] to (it["status"] to it["sent_at"]) }
        assertThat(statuses[kofi.id]).isEqualTo("SKIPPED" to null)
        assertThat(statuses[ama.id]!!.first).isEqualTo("SENT")
    }

    @Test
    fun `the email settings are stored as required flags, on by default`() {
        val defaults = jdbcTemplate.queryForMap("SELECT activity_emails, reminder_emails FROM users WHERE id = ?", ama.id)
        assertThat(defaults).isEqualTo(mapOf("activity_emails" to true, "reminder_emails" to true))

        assertThrows<DataIntegrityViolationException> {
            jdbcTemplate.update("UPDATE users SET activity_emails = NULL WHERE id = ?", ama.id)
        }
        // A skipped email is never marked sent
        assertThrows<DataIntegrityViolationException> {
            jdbcTemplate.update(
                """
                INSERT INTO email_outbox (id, user_id, notification_type, subject, body, status, sent_at)
                VALUES (?, ?, 'EXPENSE_ADDED', 's', 'b', 'SKIPPED', now())
                """.trimIndent(),
                UUID.randomUUID(),
                ama.id,
            )
        }
        verify(emailSender, never()).send(any())
    }

    private fun notify(
        type: NotificationType,
        resourceId: UUID,
    ) = transactionTemplate.executeWithoutResult {
        notificationService.notify(
            userIds = listOf(ama.id, kofi.id),
            type = type,
            message = NotificationMessage("Something happened", "Details"),
            groupId = group.id,
            resourceType = ResourceType.GROUP,
            resourceId = resourceId,
            email = true,
        )
    }

    private fun queuedFor(resourceId: UUID): List<UUID?> =
        jdbcTemplate.queryForList("SELECT user_id FROM email_outbox WHERE resource_id = ?", UUID::class.java, resourceId)

    private fun account(caller: TestUser): ResultActionsDsl = mockMvc.get("/api/v1/account") { header("Authorization", caller.bearer) }

    private fun update(
        caller: TestUser,
        json: String,
    ): ResultActionsDsl =
        mockMvc.patch("/api/v1/account") {
            header("Authorization", caller.bearer)
            contentType = MediaType.APPLICATION_JSON
            content = json
        }
}
