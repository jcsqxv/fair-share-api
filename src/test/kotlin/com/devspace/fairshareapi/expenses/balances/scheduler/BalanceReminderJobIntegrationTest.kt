package com.devspace.fairshareapi.expenses.balances.scheduler

import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.notifications.service.NotificationService
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.argThat
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.springframework.transaction.support.TransactionTemplate
import java.sql.Timestamp
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

/** The weekly reminder to everyone who owes or is owed money in a group (FS-049). */
class BalanceReminderJobIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var job: BalanceReminderJob

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    @MockitoSpyBean
    private lateinit var notificationService: NotificationService

    // In a USD group, Ama paid 90.00 shared by the three: Ama is owed 60.00, Kofi and Yaw owe 30.00 each
    private lateinit var ama: TestUser
    private lateinit var kofi: TestUser
    private lateinit var yaw: TestUser
    private lateinit var esi: TestUser
    private lateinit var group: Group

    private val now: Instant = Instant.now().truncatedTo(ChronoUnit.MILLIS)

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        kofi = createUser("Kofi")
        yaw = createUser("Yaw")
        esi = createUser("Esi")
        group = createGroup(ama, kofi, yaw, esi)
        sharedExpense(group, paidBy = ama, amount = 9000, ama, kofi, yaw)
    }

    @Test
    fun `everyone who owes or is owed is reminded, in the app and by email`() {
        job.run(now)

        assertThat(reminders()).containsExactlyInAnyOrderEntriesOf(
            mapOf(
                ama.id to ("You're owed USD 60.00 in ${group.name}" to "Confirm payments in the app when they arrive."),
                kofi.id to ("You owe USD 30.00 in ${group.name}" to "Settle up when you can."),
                yaw.id to ("You owe USD 30.00 in ${group.name}" to "Settle up when you can."),
            ),
        )
        assertThat(emailedTo()).containsExactlyInAnyOrder(ama.id, kofi.id, yaw.id)
        listOf(ama, kofi, yaw).forEach { assertThat(lastReminded(it)).isEqualTo(now) }
        // Esi is square
        assertThat(lastReminded(esi)).isNull()
    }

    @Test
    fun `someone reminded in the last 7 days is not reminded again`() {
        remindedAgo(kofi, Duration.ofDays(6))
        remindedAgo(yaw, Duration.ofDays(8))

        job.run(now)

        assertThat(reminders().keys).containsExactlyInAnyOrder(ama.id, yaw.id)
        assertThat(lastReminded(kofi)).isEqualTo(now.minus(Duration.ofDays(6)))
    }

    @Test
    fun `running again the same week sends nothing twice`() {
        job.run(now)
        job.run(now.plus(Duration.ofHours(1)))

        assertThat(count("notifications")).isEqualTo(3)
        assertThat(count("email_outbox")).isEqualTo(3)
    }

    @Test
    fun `former members and archived groups get no reminder`() {
        jdbcTemplate.update(
            "UPDATE group_members SET status = 'LEFT', left_at = joined_at WHERE group_id = ? AND user_id = ?",
            group.id,
            yaw.id,
        )
        val archived = createGroup(esi, kofi)
        sharedExpense(archived, paidBy = esi, amount = 2000, esi, kofi)
        jdbcTemplate.update("UPDATE groups SET status = 'ARCHIVED' WHERE id = ?", archived.id)

        job.run(now)

        assertThat(reminders().keys).containsExactlyInAnyOrder(ama.id, kofi.id)
        assertThat(count("notifications", archived)).isZero()
    }

    @Test
    fun `someone who turned off reminder emails is still reminded in the app`() {
        jdbcTemplate.update("UPDATE users SET reminder_emails = false WHERE id = ?", kofi.id)

        job.run(now)

        assertThat(reminders().keys).contains(kofi.id)
        assertThat(emailedTo()).containsExactlyInAnyOrder(ama.id, yaw.id)
    }

    @Test
    fun `one person's failure leaves the rest reminded, and they are tried again next time`() {
        // Stubbed inside a transaction, as the spy sits behind notify's transaction check
        transactionTemplate.executeWithoutResult {
            doThrow(IllegalStateException("Boom"))
                .whenever(notificationService)
                .notify(argThat { contains(kofi.id) }, any(), any(), any(), any(), any(), any(), any())
        }

        job.run(now)

        assertThat(reminders().keys).containsExactlyInAnyOrder(ama.id, yaw.id)
        // Rolled back with the failed reminder
        assertThat(lastReminded(kofi)).isNull()
    }

    @Test
    fun `groups are taken a batch at a time, and every batch is reached`() {
        val others = (1..3).map { createGroup(esi, kofi).also { g -> sharedExpense(g, paidBy = esi, amount = 2000, esi, kofi) } }

        job.run(now, batchSize = 2)

        (others + group).forEach { assertThat(count("notifications", it)).describedAs(it.name).isPositive() }
    }

    /** One expense paid by [paidBy] and split equally between [among]. */
    private fun sharedExpense(
        inGroup: Group,
        paidBy: TestUser,
        amount: Long,
        vararg among: TestUser,
    ) = transactionTemplate.executeWithoutResult {
        val id = UUID.randomUUID()
        jdbcTemplate.update(
            """
            INSERT INTO expenses (id, group_id, title, amount, split_type, created_by, original_currency, original_amount, exchange_rate, rate_date)
            VALUES (?, ?, 'Dinner', ?, 'EQUAL', ?, 'USD', ?, 1, CURRENT_DATE)
            """.trimIndent(),
            id,
            inGroup.id,
            amount,
            paidBy.id,
            amount,
        )
        jdbcTemplate.update(
            "INSERT INTO expense_payers (id, expense_id, user_id, amount, original_amount) VALUES (?, ?, ?, ?, ?)",
            UUID.randomUUID(),
            id,
            paidBy.id,
            amount,
            amount,
        )
        val share = amount / among.size
        among.forEach {
            jdbcTemplate.update(
                """
                INSERT INTO expense_splits (id, expense_id, user_id, amount, target_currency, exchange_rate, original_amount)
                VALUES (?, ?, ?, ?, 'USD', 1, ?)
                """.trimIndent(),
                UUID.randomUUID(),
                id,
                it.id,
                share,
                share,
            )
        }
    }

    private fun remindedAgo(
        user: TestUser,
        ago: Duration,
    ) {
        jdbcTemplate.update(
            "UPDATE group_members SET last_balance_reminder_at = ? WHERE group_id = ? AND user_id = ?",
            Timestamp.from(now.minus(ago)),
            group.id,
            user.id,
        )
    }

    private fun lastReminded(user: TestUser): Instant? =
        jdbcTemplate
            .queryForObject(
                "SELECT last_balance_reminder_at FROM group_members WHERE group_id = ? AND user_id = ?",
                Timestamp::class.java,
                group.id,
                user.id,
            )?.toInstant()

    private fun reminders(): Map<UUID, Pair<String, String?>> =
        jdbcTemplate
            .queryForList(
                "SELECT user_id, title, body FROM notifications WHERE group_id = ? AND type = 'BALANCE_REMINDER' AND resource_type = 'GROUP'",
                group.id,
            ).associate { it["user_id"] as UUID to (it["title"] as String to it["body"] as String?) }

    private fun emailedTo(): List<UUID?> =
        jdbcTemplate.queryForList(
            "SELECT user_id FROM email_outbox WHERE group_id = ? AND notification_type = 'BALANCE_REMINDER'",
            UUID::class.java,
            group.id,
        )

    private fun count(
        table: String,
        inGroup: Group = group,
    ): Int =
        jdbcTemplate.queryForObject(
            "SELECT count(*) FROM $table WHERE group_id = ? AND ${if (table == "notifications") "type" else "notification_type"} = 'BALANCE_REMINDER'",
            Int::class.java,
            inGroup.id,
        )!!
}
