package com.devspace.fairshareapi.expenses.recurring.scheduler

import com.devspace.fairshareapi.currencies.service.ExchangeRateService
import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.notifications.shown
import com.devspace.fairshareapi.shared.exception.ServiceUnavailableException
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.core.type.TypeReference
import tools.jackson.databind.json.JsonMapper
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

/** The daily job that creates the expenses recurring expenses fall due for. */
class RecurringExpenseJobIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var job: RecurringExpenseJob

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    @MockitoBean
    private lateinit var exchangeRateService: ExchangeRateService

    // A USD group: Ama is the admin; Kofi and Yaw are members. Kofi sets up the rent.
    private lateinit var ama: TestUser
    private lateinit var kofi: TestUser
    private lateinit var yaw: TestUser
    private lateinit var group: Group
    private val groups = mutableListOf<UUID>()

    private val today = LocalDate.now(ZoneOffset.UTC)

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        kofi = createUser("Kofi")
        yaw = createUser("Yaw")
        group = createGroup(ama, kofi, yaw)
        groups += group.id
    }

    /** Other suites know nothing of these rows, so this test removes its own, children first. */
    @AfterEach
    fun tearDown() {
        transactionTemplate.executeWithoutResult {
            groups.forEach { id ->
                jdbcTemplate.update("DELETE FROM expense_splits WHERE expense_id IN (SELECT id FROM expenses WHERE group_id = ?)", id)
                jdbcTemplate.update("DELETE FROM expense_payers WHERE expense_id IN (SELECT id FROM expenses WHERE group_id = ?)", id)
                jdbcTemplate.update("DELETE FROM expenses WHERE group_id = ?", id)
                jdbcTemplate.update("DELETE FROM recurring_expenses WHERE group_id = ?", id)
            }
        }
    }

    @Test
    fun `a due template creates its expense as the person who set it up`() {
        // Monthly on today's day, or the 28th late in a month
        val due = today.withDayOfMonth(today.dayOfMonth.coerceAtMost(28))
        val id = template(nextDue = due, startDate = due, dayOfMonth = due.dayOfMonth)

        job.run(today)

        val expense = expenses(id).single()
        assertThat(expense["title"]).isEqualTo("Rent")
        assertThat(expense["amount"]).isEqualTo(120000L)
        assertThat(expense["created_by"]).isEqualTo(kofi.id)
        assertThat(expense["expense_date"].toString()).isEqualTo(due.toString())
        assertThat(expense["occurrence_date"].toString()).isEqualTo(due.toString())
        assertThat(
            jdbcTemplate.queryForList(
                "SELECT user_id FROM expense_payers WHERE expense_id = ?",
                UUID::class.java,
                expense["id"],
            ),
        ).containsExactly(ama.id)
        assertThat(
            jdbcTemplate.queryForList(
                "SELECT amount FROM expense_splits WHERE expense_id = ? ORDER BY amount",
                Long::class.java,
                expense["id"],
            ),
        ).containsExactly(40000L, 40000L, 40000L)

        // The response links the expense to its template, and the creation is audited as Kofi's
        mockMvc.get("/api/v1/groups/${group.id}/expenses/${expense["id"]}") { header("Authorization", ama.bearer) }.andExpect {
            status { isOk() }
            jsonPath("$.recurringExpenseId") { value(id.toString()) }
        }
        mockMvc.get("/api/v1/groups/${group.id}/expenses") { header("Authorization", ama.bearer) }.andExpect {
            status { isOk() }
            jsonPath("$.content[0].recurringExpenseId") { value(id.toString()) }
        }
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT actor_id FROM audit_logs WHERE resource_id = ? AND action = 'EXPENSE_CREATED'",
                UUID::class.java,
                expense["id"],
            ),
        ).isEqualTo(kofi.id)
        assertThat(nextDue(id)).isEqualTo(due.plusMonths(1))

        // Everyone else on it is told in the app, as for any expense, and nobody by email
        assertThat(
            jdbcTemplate.queryForObject("SELECT count(*) FROM email_outbox WHERE resource_id = ?", Int::class.java, expense["id"]),
        ).isZero()
        assertThat(
            jdbcTemplate.queryForList(
                "SELECT user_id, ${shown(
                    "title",
                )} AS title, ${shown("body")} AS body FROM notifications WHERE resource_id = ? AND type = 'EXPENSE_ADDED'",
                expense["id"],
            ),
        ).containsExactlyInAnyOrder(
            mapOf("user_id" to ama.id, "title" to "Rent was added", "body" to "USD 1,200.00, from a recurring expense set up by Kofi"),
            mapOf("user_id" to yaw.id, "title" to "Rent was added", "body" to "USD 1,200.00, from a recurring expense set up by Kofi"),
        )
        assertThat(status(id)).isEqualTo("ACTIVE")
    }

    @Test
    fun `running again creates nothing more, even if the due date had not moved on`() {
        val id = weekly(startDate = today)

        job.run(today)
        job.run(today)
        assertThat(expenses(id)).hasSize(1)

        // Had the due date stayed behind, the period is still created only once, deleted or not
        jdbcTemplate.update("UPDATE expenses SET deleted_at = now() WHERE recurring_expense_id = ?", id)
        jdbcTemplate.update("UPDATE recurring_expenses SET next_due_date = ? WHERE id = ?", today, id)
        job.run(today)

        assertThat(
            jdbcTemplate.queryForObject("SELECT COUNT(*) FROM expenses WHERE recurring_expense_id = ?", Long::class.java, id),
        ).isEqualTo(1)
        assertThat(nextDue(id)).isEqualTo(today.plusDays(7))
    }

    @Test
    fun `a template the job missed catches up on every period it missed`() {
        val start = today.minusDays(21)
        val id = weekly(startDate = start)

        job.run(today)

        val periods = listOf(start, start.plusDays(7), start.plusDays(14), today).map { it.toString() }
        assertThat(expenses(id).map { it["occurrence_date"].toString() }).containsExactlyElementsOf(periods)
        assertThat(expenses(id).map { it["expense_date"].toString() }).containsExactlyElementsOf(periods)
        assertThat(nextDue(id)).isEqualTo(today.plusDays(7))
    }

    @Test
    fun `adding its expenses doesn't count as an edit of the template, but the job pausing it does`() {
        val id = weekly(startDate = today.minusDays(7))

        job.run(today)
        assertThat(expenses(id)).hasSize(2)
        assertThat(version(id)).isEqualTo(1)

        leave(group.id, yaw)
        job.run(today.plusDays(7))
        assertThat(status(id)).isEqualTo("PAUSED")
        assertThat(version(id)).isEqualTo(2)
    }

    @Test
    fun `a template ends after its last period`() {
        val id = weekly(startDate = today.minusDays(7), endDate = today.plusDays(3))

        job.run(today)

        assertThat(expenses(id)).hasSize(2)
        assertThat(status(id)).isEqualTo("ENDED")
        assertThat(nextDue(id)).isNull()
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT actor_id FROM audit_logs WHERE resource_id = ? AND action = 'RECURRING_EXPENSE_ENDED'",
                UUID::class.java,
                id,
            ),
        ).isEqualTo(kofi.id)
    }

    @Test
    fun `paused, ended and not yet due templates create nothing`() {
        val later = weekly(startDate = today.plusDays(1))
        val paused = weekly(startDate = today)
        val ended = weekly(startDate = today)
        jdbcTemplate.update("UPDATE recurring_expenses SET status = 'PAUSED', next_due_date = NULL WHERE id = ?", paused)
        jdbcTemplate.update("UPDATE recurring_expenses SET status = 'ENDED', next_due_date = NULL WHERE id = ?", ended)

        job.run(today)

        listOf(later, paused, ended).forEach { assertThat(expenses(it)).isEmpty() }
        assertThat(nextDue(later)).isEqualTo(today.plusDays(1))
    }

    @Test
    fun `a template whose participant has left is paused, its creator told, and other groups go on`() {
        val id = weekly(startDate = today)
        leave(group.id, yaw)

        // Another group's rent is due the same day
        val esi = createUser("Esi")
        val other = createGroup(esi, kofi)
        groups += other.id
        val otherId = weekly(startDate = today, groupId = other.id, payer = esi, splits = listOf(esi, kofi))

        job.run(today)

        assertThat(expenses(id)).isEmpty()
        assertThat(status(id)).isEqualTo("PAUSED")
        assertThat(nextDue(id)).isNull()
        assertThat(reason(id)).isEqualTo("Yaw is not an active member of the group.")
        assertThat(pausedMembers(id)).containsExactly(yaw.id.toString())
        assertThat(pausedNotices(id)).containsExactly(kofi.id)
        assertThat(
            jdbcTemplate.queryForMap(
                "SELECT ${shown(
                    "title",
                )} AS title, ${shown(
                    "body",
                )} AS body, group_id FROM notifications WHERE resource_id = ? AND type = 'RECURRING_EXPENSE_PAUSED'",
                id,
            ),
        ).isEqualTo(
            mapOf("title" to "Rent stopped repeating", "body" to "Yaw is not an active member of the group.", "group_id" to group.id),
        )
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT actor_id FROM audit_logs WHERE resource_id = ? AND action = 'RECURRING_EXPENSE_PAUSED'",
                UUID::class.java,
                id,
            ),
        ).isEqualTo(kofi.id)

        assertThat(expenses(otherId)).hasSize(1)
        assertThat(status(otherId)).isEqualTo("ACTIVE")
    }

    @Test
    fun `the reason names the people who left as they are now`() {
        val id = weekly(startDate = today)
        leave(group.id, yaw)
        job.run(today)

        rename(yaw, "Yaw Boateng")
        assertThat(reason(id)).isEqualTo("Yaw Boateng is not an active member of the group.")
        assertThat(pausedBody(id)).isEqualTo("Yaw Boateng is not an active member of the group.")

        // Deleting an account leaves it named "Deleted user"
        rename(yaw, "Deleted user")
        assertThat(reason(id)).isEqualTo("Deleted user is not an active member of the group.")
        assertThat(pausedBody(id)).isEqualTo("Deleted user is not an active member of the group.")

        // The audit entry records who, not their names
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT after::text FROM audit_logs WHERE resource_id = ? AND action = 'RECURRING_EXPENSE_PAUSED'",
                String::class.java,
                id,
            ),
        ).contains(yaw.id.toString()).doesNotContain("Yaw")
    }

    @Test
    fun `when several people have left, the reason lists them all and the notice counts them`() {
        val id = weekly(startDate = today)
        leave(group.id, yaw)
        leave(group.id, ama)
        job.run(today)

        assertThat(reason(id)).isEqualTo("Ama, Yaw are not active members of the group.")
        assertThat(pausedMembers(id)).containsExactlyInAnyOrder(ama.id.toString(), yaw.id.toString())
        assertThat(pausedBody(id)).isEqualTo("2 people on it are no longer members of the group.")

        rename(ama, "Deleted user")
        assertThat(reason(id)).isEqualTo("Deleted user, Yaw are not active members of the group.")
    }

    @Test
    fun `resuming once they are back clears who it was paused for`() {
        val id = weekly(startDate = today)
        leave(group.id, yaw)
        job.run(today)
        jdbcTemplate.update(
            "UPDATE group_members SET status = 'ACTIVE', left_at = NULL WHERE group_id = ? AND user_id = ?",
            group.id,
            yaw.id,
        )

        mockMvc.post("/api/v1/groups/${group.id}/recurring-expenses/$id/resume") { header("Authorization", kofi.bearer) }.andExpect {
            status { isOk() }
            jsonPath("$.status") { value("ACTIVE") }
            jsonPath("$.pausedReason") { value(null) }
            jsonPath("$.pausedMembers") { isEmpty() }
        }
    }

    @Test
    fun `a template whose creator has left is paused and the admins are told`() {
        val id = weekly(startDate = today, splits = listOf(ama, yaw))
        leave(group.id, kofi)

        job.run(today)

        assertThat(expenses(id)).isEmpty()
        assertThat(status(id)).isEqualTo("PAUSED")
        assertThat(reason(id, ama)).isEqualTo("The person who set up this recurring expense has left the group.")
        assertThat(pausedMembers(id, ama)).isEmpty()
        assertThat(pausedNotices(id)).containsExactly(ama.id)
    }

    @Test
    fun `a template in an archived group is paused`() {
        val id = weekly(startDate = today)
        jdbcTemplate.update("UPDATE groups SET status = 'ARCHIVED' WHERE id = ?", group.id)

        job.run(today)

        assertThat(expenses(id)).isEmpty()
        assertThat(status(id)).isEqualTo("PAUSED")
        assertThat(reason(id)).isEqualTo("The group is archived.")
        assertThat(pausedMembers(id)).isEmpty()
    }

    @Test
    fun `when exchange rates are unavailable the template stays due and is tried again next run`() {
        val id = weekly(startDate = today, currency = "EUR")
        whenever(exchangeRateService.getRateOn(eq("EUR"), eq("USD"), any()))
            .thenThrow(ServiceUnavailableException(message = "Provider service not available"))

        job.run(today)

        assertThat(expenses(id)).isEmpty()
        assertThat(status(id)).isEqualTo("ACTIVE")
        assertThat(nextDue(id)).isEqualTo(today)
        assertThat(pausedNotices(id)).isEmpty()
    }

    private fun weekly(
        startDate: LocalDate,
        endDate: LocalDate? = null,
        groupId: UUID = group.id,
        payer: TestUser = ama,
        splits: List<TestUser> = listOf(ama, kofi, yaw),
        currency: String = "USD",
    ): UUID =
        template(
            nextDue = startDate,
            startDate = startDate,
            dayOfMonth = null,
            endDate = endDate,
            groupId = groupId,
            payer = payer,
            splits = splits,
            currency = currency,
        )

    private fun template(
        nextDue: LocalDate,
        startDate: LocalDate,
        dayOfMonth: Int?,
        endDate: LocalDate? = null,
        groupId: UUID = group.id,
        payer: TestUser = ama,
        splits: List<TestUser> = listOf(ama, kofi, yaw),
        currency: String = "USD",
    ): UUID {
        val id = UUID.randomUUID()
        jdbcTemplate.update(
            """
            INSERT INTO recurring_expenses
                (id, group_id, created_by, title, amount, currency, split_type, each_paid_own_share,
                 frequency, day_of_month, start_date, end_date, next_due_date)
            VALUES (?, ?, ?, 'Rent', 120000, ?, 'EQUAL', false, ?, ?, ?, ?, ?)
            """.trimIndent(),
            id,
            groupId,
            kofi.id,
            currency,
            if (dayOfMonth == null) "WEEKLY" else "MONTHLY",
            dayOfMonth,
            startDate,
            endDate,
            nextDue,
        )
        jdbcTemplate.update(
            "INSERT INTO recurring_expense_payers (recurring_expense_id, position, user_id) VALUES (?, 0, ?)",
            id,
            payer.id,
        )
        splits.forEachIndexed { position, user ->
            jdbcTemplate.update(
                "INSERT INTO recurring_expense_splits (recurring_expense_id, position, user_id) VALUES (?, ?, ?)",
                id,
                position,
                user.id,
            )
        }
        return id
    }

    private fun leave(
        groupId: UUID,
        user: TestUser,
    ) {
        jdbcTemplate.update(
            "UPDATE group_members SET status = 'LEFT', left_at = joined_at WHERE group_id = ? AND user_id = ?",
            groupId,
            user.id,
        )
    }

    private fun expenses(template: UUID): List<Map<String, Any?>> =
        jdbcTemplate.queryForList(
            "SELECT * FROM expenses WHERE recurring_expense_id = ? AND deleted_at IS NULL ORDER BY occurrence_date",
            template,
        )

    private fun status(id: UUID): String =
        jdbcTemplate.queryForObject("SELECT status FROM recurring_expenses WHERE id = ?", String::class.java, id)!!

    private fun version(id: UUID): Long =
        jdbcTemplate.queryForObject("SELECT version FROM recurring_expenses WHERE id = ?", Long::class.java, id)!!

    private fun nextDue(id: UUID): LocalDate? =
        jdbcTemplate.queryForObject("SELECT next_due_date FROM recurring_expenses WHERE id = ?", LocalDate::class.java, id)

    private fun rename(
        user: TestUser,
        name: String,
    ) {
        jdbcTemplate.update("UPDATE users SET display_name = ? WHERE id = ?", name, user.id)
    }

    // The recurring expense as a member sees it
    private fun shownTo(
        id: UUID,
        viewer: TestUser,
    ): Map<String, Any?> {
        val body =
            mockMvc
                .get("/api/v1/groups/${group.id}/recurring-expenses/$id") { header("Authorization", viewer.bearer) }
                .andExpect { status { isOk() } }
                .andReturn()
                .response.contentAsString
        return JsonMapper.builder().build().readValue(body, object : TypeReference<Map<String, Any?>>() {})
    }

    private fun reason(
        id: UUID,
        viewer: TestUser = kofi,
    ): String? = shownTo(id, viewer)["pausedReason"] as String?

    @Suppress("UNCHECKED_CAST")
    private fun pausedMembers(
        id: UUID,
        viewer: TestUser = kofi,
    ): List<String> = (shownTo(id, viewer)["pausedMembers"] as List<Map<String, Any?>>?).orEmpty().map { it["id"] as String }

    private fun pausedBody(id: UUID): String =
        jdbcTemplate.queryForObject(
            "SELECT ${shown("body")} FROM notifications WHERE resource_id = ? AND type = 'RECURRING_EXPENSE_PAUSED'",
            String::class.java,
            id,
        )!!

    private fun pausedNotices(id: UUID): List<UUID?> =
        jdbcTemplate.queryForList(
            "SELECT user_id FROM notifications WHERE resource_id = ? AND type = 'RECURRING_EXPENSE_PAUSED'",
            UUID::class.java,
            id,
        )
}
