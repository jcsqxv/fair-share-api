package com.devspace.fairshareapi.notifications.service

import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.notifications.domain.NotificationType
import com.devspace.fairshareapi.notifications.domain.ResourceType
import com.devspace.fairshareapi.notifications.shown
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.post
import org.springframework.transaction.IllegalTransactionStateException
import org.springframework.transaction.support.TransactionTemplate
import java.util.UUID

/** Notifications are saved with their text and group, in the transaction of the change they report. */
class NotificationServiceIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var notificationService: NotificationService

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    private lateinit var ama: TestUser
    private lateinit var kofi: TestUser
    private lateinit var group: Group
    private val resourceId = UUID.randomUUID()

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        kofi = createUser("Kofi")
        group = createGroup(ama, kofi)
    }

    @Test
    fun `one unread notification is saved per recipient, with its text and group`() {
        transactionTemplate.executeWithoutResult { notifyBoth() }

        val rows =
            jdbcTemplate.queryForList(
                "SELECT user_id, group_id, ${shown(
                    "title",
                )} AS title, ${shown("body")} AS body, read, resource_type FROM notifications WHERE resource_id = ? ORDER BY user_id",
                resourceId,
            )
        assertThat(rows.map { it["user_id"] }).containsExactlyInAnyOrder(ama.id, kofi.id)
        rows.forEach {
            assertThat(it["group_id"]).isEqualTo(group.id)
            assertThat(it["title"]).isEqualTo("Ama disputed your payment of USD 1,200.00")
            assertThat(it["body"]).isEqualTo("Not received")
            assertThat(it["read"]).isEqualTo(false)
            assertThat(it["resource_type"]).isEqualTo("SETTLEMENT")
        }
    }

    @Test
    fun `an email to each recipient waits in the outbox, written with the notification`() {
        transactionTemplate.executeWithoutResult { notifyBoth() }

        val emails =
            jdbcTemplate.queryForList(
                "SELECT user_id, notification_type, ${shown(
                    "subject",
                )} AS subject, ${shown("body")} AS body, group_id, resource_id, status FROM email_outbox WHERE resource_id = ?",
                resourceId,
            )
        assertThat(emails.map { it["user_id"] }).containsExactlyInAnyOrder(ama.id, kofi.id)
        emails.forEach {
            assertThat(it["notification_type"]).isEqualTo("SETTLEMENT_DISPUTED")
            assertThat(it["subject"]).isEqualTo("Ama disputed your payment of USD 1,200.00")
            assertThat(it["body"]).isEqualTo("Not received")
            assertThat(it["group_id"]).isEqualTo(group.id)
            assertThat(it["status"]).isEqualTo("PENDING")
        }
    }

    @Test
    fun `an email-only notice, such as a removal, saves no in-app notification`() {
        mockMvc
            .delete("/api/v1/groups/${group.id}/members/${kofi.id}") { header("Authorization", ama.bearer) }
            .andExpect { status { isNoContent() } }

        assertThat(
            jdbcTemplate.queryForList(
                "SELECT ${shown(
                    "subject",
                )} AS subject, ${shown("body")} AS body FROM email_outbox WHERE user_id = ? AND notification_type = 'MEMBER_REMOVED'",
                kofi.id,
            ),
        ).containsExactly(mapOf("subject" to "You were removed from ${group.name}", "body" to "You were removed from ${group.name}"))
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM notifications WHERE user_id = ? AND type = 'MEMBER_REMOVED'",
                Long::class.java,
                kofi.id,
            ),
        ).isZero()
    }

    @Test
    fun `a change that is rolled back leaves no notification`() {
        transactionTemplate.executeWithoutResult { status ->
            notifyBoth()
            status.setRollbackOnly()
        }

        assertThat(count()).isZero()
    }

    @Test
    fun `notifications are only sent inside the change's transaction`() {
        assertThrows<IllegalTransactionStateException> { notifyBoth() }
        assertThat(count()).isZero()
    }

    @Test
    fun `the others are told when a member leaves`() {
        val yaw = createUser("Yaw")
        val flat = createGroup(ama, kofi, yaw)

        mockMvc.post("/api/v1/groups/${flat.id}/leave") { header("Authorization", yaw.bearer) }.andExpect { status { isNoContent() } }

        assertThat(
            jdbcTemplate.queryForList(
                "SELECT user_id, ${shown("title")} AS title, group_id FROM notifications WHERE type = 'MEMBER_LEFT' AND group_id = ?",
                flat.id,
            ),
        ).containsExactlyInAnyOrder(
            mapOf("user_id" to ama.id, "title" to "Yaw left ${flat.name}", "group_id" to flat.id),
            mapOf("user_id" to kofi.id, "title" to "Yaw left ${flat.name}", "group_id" to flat.id),
        )
    }

    private fun notifyBoth() {
        notificationService.notify(
            userIds = listOf(ama.id, kofi.id),
            type = NotificationType.SETTLEMENT_DISPUTED,
            message = NotificationTexts.settlementDisputed(ama.id, 120000, "USD", "Not received"),
            groupId = group.id,
            resourceType = ResourceType.SETTLEMENT,
            resourceId = resourceId,
        )
    }

    // Notifications and emails both
    private fun count(): Long =
        jdbcTemplate.queryForObject(
            "SELECT (SELECT COUNT(*) FROM notifications WHERE resource_id = ?) + (SELECT COUNT(*) FROM email_outbox WHERE resource_id = ?)",
            Long::class.java,
            resourceId,
            resourceId,
        )!!
}
