package com.devspace.fairshareapi.expenses.controller

import com.devspace.fairshareapi.expenses.balances.service.BalanceService
import com.devspace.fairshareapi.expenses.recurring.repository.RecurringExpenseRepository
import com.devspace.fairshareapi.expenses.repository.ExpenseRepository
import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import com.jayway.jsonpath.JsonPath
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.request
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** An edit made on an outdated version of an expense or a recurring expense is refused. */
class EditConflictIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    @Autowired
    private lateinit var balanceService: BalanceService

    @Autowired
    private lateinit var expenseRepository: ExpenseRepository

    @Autowired
    private lateinit var recurringExpenseRepository: RecurringExpenseRepository

    // A USD group: Ama is the admin; Kofi is a member and adds everything
    private lateinit var ama: TestUser
    private lateinit var kofi: TestUser
    private lateinit var group: Group

    private val today = LocalDate.now(ZoneOffset.UTC)
    private val expenses get() = "/api/v1/groups/${group.id}/expenses"
    private val templates get() = "/api/v1/groups/${group.id}/recurring-expenses"

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        kofi = createUser("Kofi")
        group = createGroup(ama, kofi)
    }

    /** Other suites' cleanup can't see deleted expenses and knows nothing of recurring ones. */
    @AfterEach
    fun tearDown() {
        transactionTemplate.executeWithoutResult {
            jdbcTemplate.update("DELETE FROM expenses WHERE group_id = ?", group.id)
            jdbcTemplate.update("DELETE FROM recurring_expenses WHERE group_id = ?", group.id)
        }
    }

    @Test
    fun `of two simultaneous edits of the same version of an expense, one is saved and one refused`() {
        repeat(ROUNDS) {
            val id = add(expenses, expense())

            val answers =
                atOnce(
                    { put(ama, "$expenses/$id", expense(title = "Renamed", version = 1)).outcome() },
                    { put(kofi, "$expenses/$id", expense(amount = 2000, version = 1)).outcome() },
                )

            assertThat(answers).containsExactlyInAnyOrder(200 to null, 409 to "EDIT_CONFLICT")
            // Only the winner's change is there
            val won = if (answers[0].first == 200) "Renamed" to 1000 else "Dinner" to 2000
            val stored = details("$expenses/$id")
            assertThat(stored.read<String>("$.title") to stored.read<Int>("$.groupAmount")).isEqualTo(won)
            assertThat(stored.read<Int>("$.version")).isEqualTo(2)
            assertThat(edits(id)).isEqualTo(1)
        }
    }

    @Test
    fun `of two simultaneous edits of the same version of a recurring expense, one is saved and one refused`() {
        repeat(ROUNDS) {
            val id = add(templates, template())

            val answers =
                atOnce(
                    { put(ama, "$templates/$id", template(title = "Renamed", version = 1)).outcome() },
                    { put(kofi, "$templates/$id", template(amount = 2000, version = 1)).outcome() },
                )

            assertThat(answers).containsExactlyInAnyOrder(200 to null, 409 to "EDIT_CONFLICT")
            val won = if (answers[0].first == 200) "Renamed" to 1000 else "Rent" to 2000
            val stored = details("$templates/$id")
            assertThat(stored.read<String>("$.title") to stored.read<Int>("$.amount")).isEqualTo(won)
            assertThat(stored.read<Int>("$.version")).isEqualTo(2)
            assertThat(edits(id)).isEqualTo(1)
        }
    }

    /** Without the group's lock, which makes edits take turns: the statement alone lets only one through. */
    @Test
    fun `the database itself lets one of two through, even when both have read the same version`() {
        val expense = add(expenses, expense())
        val template = add(templates, template())
        val counts =
            listOf(
                "SELECT version FROM expenses WHERE id = '$expense'" to { expenseRepository.countUp(expense, 1) },
                "SELECT version FROM recurring_expenses WHERE id = '$template'" to { recurringExpenseRepository.countUp(template, 1) },
            )
        counts.forEach { (read, countUp) ->
            val bothHaveRead = CyclicBarrier(2)
            val claim = {
                transactionTemplate.execute {
                    assertThat(jdbcTemplate.queryForObject(read, Long::class.java)).isEqualTo(1)
                    bothHaveRead.await(10, TimeUnit.SECONDS)
                    countUp()
                }
            }
            assertThat(atOnce(claim, claim)).containsExactlyInAnyOrder(2L, null)
        }
    }

    @Test
    fun `a refused edit changes nothing, tells nobody and leaves no activity`() {
        val id = add(expenses, expense())
        put(ama, "$expenses/$id", expense(title = "Lunch", version = 1)).andExpect {
            status { isOk() }
            jsonPath("$.version") { value(2) }
        }
        val before = snapshot(id)

        put(kofi, "$expenses/$id", expense(amount = 5000, version = 1)).andExpect {
            status { isConflict() }
            jsonPath("$.error.code") { value("EDIT_CONFLICT") }
        }

        assertThat(snapshot(id)).isEqualTo(before)
    }

    @Test
    fun `a retry of an edit that was saved is answered as saved, and changes nothing more`() {
        val id = add(expenses, expense())
        val edit = expense(title = " Lunch ", amount = 1001, version = 1)
        put(kofi, "$expenses/$id", edit).andExpect { status { isOk() } }
        val before = snapshot(id)

        put(kofi, "$expenses/$id", edit).andExpect {
            status { isOk() }
            jsonPath("$.title") { value("Lunch") }
            jsonPath("$.version") { value(2) }
        }
        assertThat(snapshot(id)).isEqualTo(before)

        val templateId = add(templates, template())
        val templateEdit = template(title = " Rent and water ", version = 1)
        put(kofi, "$templates/$templateId", templateEdit).andExpect { status { isOk() } }
        put(kofi, "$templates/$templateId", templateEdit).andExpect {
            status { isOk() }
            jsonPath("$.version") { value(2) }
        }
        assertThat(edits(templateId)).isEqualTo(1)
    }

    @Test
    fun `an outdated edit that differs in any one field is refused`() {
        val id = add(expenses, expense())
        put(kofi, "$expenses/$id", expense(title = "Lunch")).andExpect { status { isOk() } }
        listOf(
            expense(version = 1),
            expense(title = "Lunch", amount = 1002, version = 1),
            expense(title = "Lunch", payer = ama, version = 1),
            expense(title = "Lunch", people = listOf(kofi), version = 1),
            expense(title = "Lunch", date = today.minusDays(1), version = 1),
            expense(title = "Lunch", extra = """"notes": "Cash",""", version = 1),
            expense(title = "Lunch", extra = """"category": "Food",""", version = 1),
        ).forEach { put(kofi, "$expenses/$id", it).andExpect { status { isConflict() } } }

        val templateId = add(templates, template())
        put(kofi, "$templates/$templateId", template(title = "Flat")).andExpect { status { isOk() } }
        listOf(
            template(version = 1),
            template(title = "Flat", amount = 1002, version = 1),
            template(title = "Flat", day = 6, version = 1),
            template(title = "Flat", payer = ama, version = 1),
        ).forEach { put(kofi, "$templates/$templateId", it).andExpect { status { isConflict() } } }
    }

    @Test
    fun `without a version an edit is saved whatever the current version is`() {
        val id = add(expenses, expense())
        put(ama, "$expenses/$id", expense(title = "Lunch")).andExpect { status { isOk() } }
        put(kofi, "$expenses/$id", expense(title = "Supper")).andExpect {
            status { isOk() }
            jsonPath("$.title") { value("Supper") }
            jsonPath("$.version") { value(3) }
        }

        val templateId = add(templates, template())
        put(ama, "$templates/$templateId", template(title = "Flat")).andExpect { status { isOk() } }
        put(kofi, "$templates/$templateId", template(title = "House")).andExpect {
            status { isOk() }
            jsonPath("$.version") { value(3) }
        }
    }

    @Test
    fun `deleting and restoring count the version up, and a deleted expense is still not found`() {
        val id = add(expenses, expense())

        send(HttpMethod.DELETE, kofi, "$expenses/$id").andExpect { status { isNoContent() } }
        assertThat(details("$expenses/$id").read<Int>("$.version")).isEqualTo(2)
        put(kofi, "$expenses/$id", expense(title = "Lunch", version = 1)).andExpect { status { isNotFound() } }

        send(HttpMethod.POST, kofi, "$expenses/$id/restore").andExpect { jsonPath("$.version") { value(3) } }
        // It is back already, so this one changes nothing
        send(HttpMethod.POST, kofi, "$expenses/$id/restore").andExpect { jsonPath("$.version") { value(3) } }
        put(kofi, "$expenses/$id", expense(title = "Lunch", version = 1)).andExpect { status { isConflict() } }
        put(kofi, "$expenses/$id", expense(title = "Lunch", version = 3)).andExpect { status { isOk() } }
    }

    @Test
    fun `pausing, resuming and ending count the version up`() {
        val id = add(templates, template())
        listOf("pause" to 2, "resume" to 3, "end" to 4).forEach { (action, version) ->
            send(HttpMethod.POST, kofi, "$templates/$id/$action").andExpect {
                status { isOk() }
                jsonPath("$.version") { value(version) }
            }
        }
        assertThat(details("$templates/$id").read<Int>("$.version")).isEqualTo(4)
    }

    @Test
    fun `an edit that fails its checks doesn't count the version up`() {
        val id = add(expenses, expense())
        put(kofi, "$expenses/$id", expense(payer = createUser("Outsider"), version = 1)).andExpect { status { isBadRequest() } }
        assertThat(details("$expenses/$id").read<Int>("$.version")).isEqualTo(1)
    }

    /** Runs both at the same moment, each on its own thread. */
    private fun <T> atOnce(
        first: () -> T,
        second: () -> T,
    ): List<T> {
        val start = CyclicBarrier(2)
        val pool = Executors.newFixedThreadPool(2)
        try {
            return listOf(first, second)
                .map { action ->
                    pool.submit<T> {
                        start.await(10, TimeUnit.SECONDS)
                        action()
                    }
                }.map { it.get(30, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
    }

    private fun ResultActionsDsl.outcome(): Pair<Int, String?> {
        val response = andReturn().response
        return response.status to if (response.status == 200) null else JsonPath.read(response.contentAsString, "$.error.code")
    }

    /** Everything a refused edit must leave alone. */
    private fun snapshot(id: UUID): List<Any?> =
        listOf(
            jdbcTemplate.queryForMap("SELECT * FROM expenses WHERE id = ?", id),
            jdbcTemplate.queryForList("SELECT * FROM expense_splits WHERE expense_id = ? ORDER BY id", id).map { it.toString() },
            listOf(ama, kofi).map { balanceService.getDerivedBalance(group.id, it.id) },
            jdbcTemplate.queryForObject("SELECT count(*) FROM notifications WHERE resource_id = ?", Long::class.java, id),
            jdbcTemplate.queryForObject("SELECT count(*) FROM audit_logs WHERE resource_id = ?", Long::class.java, id),
        )

    private fun edits(id: UUID): Int =
        jdbcTemplate.queryForObject(
            "SELECT count(*) FROM audit_logs WHERE resource_id = ? AND action LIKE '%UPDATED'",
            Int::class.java,
            id,
        )!!

    private fun expense(
        title: String = "Dinner",
        amount: Long = 1000,
        payer: TestUser = kofi,
        people: List<TestUser> = listOf(ama, kofi),
        date: LocalDate = today,
        extra: String = "",
        version: Long? = null,
    ) = """{"title": "$title", "amount": $amount, "payers": [{"userId": "${payer.id}"}], "expenseDate": "$date", $extra
        ${versionField(version)} "splitType": "EQUAL", "splits": [${people.joinToString { """{"userId": "${it.id}"}""" }}]}"""

    private fun template(
        title: String = "Rent",
        amount: Long = 1000,
        payer: TestUser = kofi,
        day: Int = 5,
        version: Long? = null,
    ) = """{"title": "$title", "amount": $amount, "payers": [{"userId": "${payer.id}"}], "frequency": "MONTHLY", "dayOfMonth": $day,
        ${versionField(
        version,
    )} "startDate": "$today", "splitType": "EQUAL", "splits": [{"userId": "${ama.id}"}, {"userId": "${kofi.id}"}]}"""

    private fun versionField(version: Long?) = version?.let { "\"version\": $it," }.orEmpty()

    /** Adds as Kofi; everything new is at version 1. */
    private fun add(
        path: String,
        body: String,
    ): UUID {
        val response = send(HttpMethod.POST, kofi, path, body).andExpect { status { isCreated() } }.andReturn().response
        val json = JsonPath.parse(response.contentAsString)
        assertThat(json.read<Int>("$.version")).isEqualTo(1)
        return UUID.fromString(json.read("$.id"))
    }

    private fun details(path: String) = JsonPath.parse(send(HttpMethod.GET, ama, path).andReturn().response.contentAsString)

    private fun put(
        caller: TestUser,
        path: String,
        body: String,
    ) = send(HttpMethod.PUT, caller, path, body)

    private fun send(
        method: HttpMethod,
        caller: TestUser,
        path: String,
        body: String? = null,
    ): ResultActionsDsl =
        mockMvc.request(method, path) {
            header("Authorization", caller.bearer)
            contentType = MediaType.APPLICATION_JSON
            body?.let { content = it }
        }

    private companion object {
        const val ROUNDS = 5
    }
}
