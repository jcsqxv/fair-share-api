package com.devspace.fairshareapi.expenses.recurring.controller

import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import com.jayway.jsonpath.JsonPath
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.containsString
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

/** Editing a recurring expense, and pausing, resuming and ending it (FS-067). */
class RecurringExpenseLifecycleIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    // A USD group: Ama is the admin; Kofi and Yaw are members
    private lateinit var ama: TestUser
    private lateinit var kofi: TestUser
    private lateinit var yaw: TestUser
    private lateinit var outsider: TestUser
    private lateinit var group: Group

    private val today = LocalDate.now(ZoneOffset.UTC)
    private val nextMonth20 = today.plusMonths(1).withDayOfMonth(20)

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        kofi = createUser("Kofi")
        yaw = createUser("Yaw")
        outsider = createUser("Outsider")
        group = createGroup(ama, kofi, yaw)
    }

    /** Other suites' cleanup knows nothing of recurring expenses, so this test removes its own rows. */
    @AfterEach
    fun tearDown() {
        transactionTemplate.executeWithoutResult {
            jdbcTemplate.update("DELETE FROM recurring_expenses WHERE group_id = ?", group.id)
        }
    }

    @Test
    fun `the creator edits a template, and only later expenses change`() {
        val id = setUp(kofi)

        edit(
            kofi,
            id,
            rent(
                title = "Rent and service charge",
                amount = 150000,
                splits = """[{"userId":"${yaw.id}"},{"userId":"${kofi.id}"},{"userId":"${ama.id}"}]""",
                dayOfMonth = 25,
            ),
        ).andExpect {
            status { isOk() }
            jsonPath("$.title") { value("Rent and service charge") }
            jsonPath("$.amount") { value(150000) }
            jsonPath("$.splits[0].user.id") { value(yaw.id.toString()) }
            jsonPath("$.splits[2].user.id") { value(ama.id.toString()) }
            jsonPath("$.dayOfMonth") { value(25) }
            jsonPath("$.nextDueDate") { value(nextMonth20.withDayOfMonth(25).toString()) }
            jsonPath("$.status") { value("ACTIVE") }
        }
        assertThat(
            jdbcTemplate.queryForList(
                "SELECT user_id FROM recurring_expense_splits WHERE recurring_expense_id = ? ORDER BY position",
                UUID::class.java,
                id,
            ),
        ).containsExactly(yaw.id, kofi.id, ama.id)
    }

    @Test
    fun `only the creator or an admin can change a template`() {
        val id = setUp(kofi)

        edit(ama, id, rent(title = "Rent (edited by the admin)")).andExpect { status { isOk() } }
        listOf(yaw, outsider).forEach { caller ->
            edit(caller, id, rent()).andExpect { status { isForbidden() } }
            listOf("pause", "resume", "end").forEach { action -> act(caller, id, action).andExpect { status { isForbidden() } } }
        }
        assertThat(statusOf(id)).isEqualTo("ACTIVE")
    }

    @Test
    fun `an edit is checked like a new template, except an unchanged start date may have passed`() {
        val id = setUp(kofi)

        edit(kofi, id, rent(payers = """[{"userId":"${outsider.id}"}]""")).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.message", containsString("is not an active member"))
        }
        edit(kofi, id, rent(startDate = today.minusDays(1))).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.message", containsString("start date"))
        }

        // A template that started a while ago keeps its start date through an edit
        val started = today.minusMonths(2).withDayOfMonth(1)
        jdbcTemplate.update("UPDATE recurring_expenses SET start_date = ? WHERE id = ?", started, id)
        edit(kofi, id, rent(startDate = started, dayOfMonth = 1)).andExpect {
            status { isOk() }
            jsonPath("$.startDate") { value(started.toString()) }
            jsonPath("$.nextDueDate") { value(firstOfMonthOnOrAfter(today).toString()) }
        }
    }

    @Test
    fun `pausing stops a template, and resuming skips the periods it was paused`() {
        val id = setUp(kofi, rent(frequency = "WEEKLY", dayOfMonth = null, startDate = today))

        act(kofi, id, "pause").andExpect {
            status { isOk() }
            jsonPath("$.status") { value("PAUSED") }
            jsonPath("$.nextDueDate") { value(null) }
        }
        act(kofi, id, "pause").andExpect { jsonPath("$.error.code") { value("INVALID_STATE_TRANSITION") } }

        // Paused ten days ago, with a reason from the job: the due dates in between are skipped
        jdbcTemplate.update(
            "UPDATE recurring_expenses SET start_date = ?, paused_reason = 'Esi has left the group' WHERE id = ?",
            today.minusDays(10),
            id,
        )
        act(kofi, id, "resume").andExpect {
            status { isOk() }
            jsonPath("$.status") { value("ACTIVE") }
            jsonPath("$.nextDueDate") { value(today.plusDays(4).toString()) }
            jsonPath("$.pausedReason") { value(null) }
        }
        act(kofi, id, "resume").andExpect { jsonPath("$.error.code") { value("INVALID_STATE_TRANSITION") } }
    }

    @Test
    fun `a template can't be resumed while someone on it has left`() {
        val id = setUp(kofi)
        act(kofi, id, "pause").andExpect { status { isOk() } }
        jdbcTemplate.update(
            "UPDATE group_members SET status = 'LEFT', left_at = joined_at WHERE group_id = ? AND user_id = ?",
            group.id,
            yaw.id,
        )

        act(kofi, id, "resume").andExpect {
            status { isBadRequest() }
            jsonPath("$.error.message", containsString("is not an active member"))
        }
        assertThat(statusOf(id)).isEqualTo("PAUSED")
    }

    @Test
    fun `resuming a template whose end date has passed ends it`() {
        val id = setUp(kofi)
        act(kofi, id, "pause").andExpect { status { isOk() } }
        jdbcTemplate.update(
            "UPDATE recurring_expenses SET start_date = ?, end_date = ? WHERE id = ?",
            today.minusMonths(3),
            today.minusDays(1),
            id,
        )

        act(kofi, id, "resume").andExpect {
            status { isOk() }
            jsonPath("$.status") { value("ENDED") }
            jsonPath("$.nextDueDate") { value(null) }
        }
    }

    @Test
    fun `an active or paused template can be ended, and an ended one changes no more`() {
        val active = setUp(kofi)
        val paused = setUp(kofi)
        act(kofi, paused, "pause").andExpect { status { isOk() } }

        listOf(active, paused).forEach { id ->
            act(ama, id, "end").andExpect {
                status { isOk() }
                jsonPath("$.status") { value("ENDED") }
                jsonPath("$.nextDueDate") { value(null) }
            }
            listOf("pause", "resume", "end").forEach { action ->
                act(kofi, id, action).andExpect {
                    status { isBadRequest() }
                    jsonPath("$.error.code") { value("INVALID_STATE_TRANSITION") }
                }
            }
            edit(kofi, id, rent()).andExpect { jsonPath("$.error.code") { value("INVALID_STATE_TRANSITION") } }
            assertThat(statusOf(id)).isEqualTo("ENDED")
        }
    }

    @Test
    fun `nothing changes in an archived group`() {
        val id = setUp(kofi)
        jdbcTemplate.update("UPDATE groups SET status = 'ARCHIVED' WHERE id = ?", group.id)

        edit(kofi, id, rent()).andExpect { jsonPath("$.error.code") { value("ARCHIVED_GROUP") } }
        listOf("pause", "resume", "end").forEach { action ->
            act(kofi, id, action).andExpect {
                status { isBadRequest() }
                jsonPath("$.error.code") { value("ARCHIVED_GROUP") }
            }
        }
        assertThat(statusOf(id)).isEqualTo("ACTIVE")
    }

    @Test
    fun `each change is audited`() {
        val id = setUp(kofi)

        edit(kofi, id, rent(amount = 130000)).andExpect { status { isOk() } }
        act(kofi, id, "pause").andExpect { status { isOk() } }
        act(kofi, id, "resume").andExpect { status { isOk() } }
        act(ama, id, "end").andExpect { status { isOk() } }

        val rows =
            jdbcTemplate.queryForList(
                """SELECT action, actor_id, "after"::text AS after FROM audit_logs WHERE resource_id = ? ORDER BY "timestamp"""",
                id,
            )
        assertThat(rows.map { it["action"] }).containsExactly(
            "RECURRING_EXPENSE_CREATED",
            "RECURRING_EXPENSE_UPDATED",
            "RECURRING_EXPENSE_PAUSED",
            "RECURRING_EXPENSE_RESUMED",
            "RECURRING_EXPENSE_ENDED",
        )
        assertThat(rows[1]["after"] as String).contains("130000")
        assertThat(rows.last()["actor_id"]).isEqualTo(ama.id)
    }

    private fun firstOfMonthOnOrAfter(date: LocalDate): LocalDate = if (date.dayOfMonth == 1) date else date.plusMonths(1).withDayOfMonth(1)

    private fun rent(
        title: String = "Rent",
        amount: Long = 120000,
        payers: String = """[{"userId":"${ama.id}"}]""",
        splits: String = """[{"userId":"${ama.id}"},{"userId":"${kofi.id}"},{"userId":"${yaw.id}"}]""",
        frequency: String = "MONTHLY",
        dayOfMonth: Int? = 1,
        startDate: LocalDate = nextMonth20,
    ): String =
        listOfNotNull(
            "\"title\": \"$title\"",
            "\"amount\": $amount",
            "\"payers\": $payers",
            "\"splitType\": \"EQUAL\"",
            "\"splits\": $splits",
            "\"frequency\": \"$frequency\"",
            dayOfMonth?.let { "\"dayOfMonth\": $it" },
            "\"startDate\": \"$startDate\"",
        ).joinToString(", ", "{", "}")

    private fun setUp(
        caller: TestUser,
        body: String = rent(),
    ): UUID =
        UUID.fromString(
            JsonPath.read(
                mockMvc
                    .post("/api/v1/groups/${group.id}/recurring-expenses") {
                        header("Authorization", caller.bearer)
                        contentType = MediaType.APPLICATION_JSON
                        content = body
                    }.andExpect { status { isCreated() } }
                    .andReturn()
                    .response.contentAsString,
                "$.id",
            ),
        )

    private fun edit(
        caller: TestUser,
        id: UUID,
        body: String,
    ): ResultActionsDsl =
        mockMvc.put("/api/v1/groups/${group.id}/recurring-expenses/$id") {
            header("Authorization", caller.bearer)
            contentType = MediaType.APPLICATION_JSON
            content = body
        }

    private fun act(
        caller: TestUser,
        id: UUID,
        action: String,
    ): ResultActionsDsl =
        mockMvc.post("/api/v1/groups/${group.id}/recurring-expenses/$id/$action") { header("Authorization", caller.bearer) }

    private fun statusOf(id: UUID): String =
        jdbcTemplate.queryForObject("SELECT status FROM recurring_expenses WHERE id = ?", String::class.java, id)!!
}
