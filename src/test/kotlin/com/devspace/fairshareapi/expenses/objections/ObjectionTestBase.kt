package com.devspace.fairshareapi.expenses.objections

import com.devspace.fairshareapi.expenses.balances.service.BalanceService
import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import com.jayway.jsonpath.DocumentContext
import com.jayway.jsonpath.JsonPath
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.request
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

/** Requests about expenses, objections and payments, and what must always be true of a group's balances. */
abstract class ObjectionTestBase : ApiSecurityTestBase() {
    @Autowired
    protected lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    protected lateinit var transactionTemplate: TransactionTemplate

    @Autowired
    protected lateinit var balanceService: BalanceService

    private val groups = mutableListOf<UUID>()

    protected data class Answer(
        val status: Int,
        val body: String,
        val replayed: Boolean,
    ) {
        val json: DocumentContext get() = JsonPath.parse(body)
        val code: String? get() = if (status < 400) null else json.read("$.error.code")

        fun ok(): Answer = apply { assertThat(status).`as`(body).isLessThan(300) }

        fun refused(
            status: Int,
            code: String,
        ) = assertThat(this.status to this.code).`as`(body).isEqualTo(status to code)
    }

    protected fun newGroup(
        admin: TestUser,
        vararg members: TestUser,
    ): Group = createGroup(admin, *members).also { groups += it.id }

    /** Other suites' cleanup can't see deleted expenses and knows nothing of settlements. */
    @AfterEach
    fun removeWhatWasAdded() {
        transactionTemplate.executeWithoutResult {
            groups.forEach {
                jdbcTemplate.update("DELETE FROM settlements WHERE group_id = ?", it)
                jdbcTemplate.update("DELETE FROM expenses WHERE group_id = ?", it)
            }
        }
    }

    protected fun send(
        method: HttpMethod,
        caller: TestUser,
        path: String,
        body: String? = null,
        key: UUID? = null,
    ): Answer {
        val response =
            mockMvc
                .request(method, "/api/v1$path") {
                    header("Authorization", caller.bearer)
                    key?.let { header("Idempotency-Key", it) }
                    contentType = MediaType.APPLICATION_JSON
                    body?.let { content = it }
                }.andReturn()
                .response
        return Answer(response.status, response.contentAsString, response.getHeader("Idempotent-Replayed") == "true")
    }

    protected fun expenseBody(
        payers: List<Pair<TestUser, Long>>,
        shares: List<Pair<TestUser, Long>>,
        title: String = "Dinner",
        version: Long? = null,
        date: LocalDate = LocalDate.now(ZoneOffset.UTC),
    ) = """{"title": "$title", "amount": ${shares.sumOf { it.second }}, "expenseDate": "$date", "splitType": "EXACT",
        ${version?.let { "\"version\": $it," }.orEmpty()} "payers": [${payers.joinToString { it.json() }}],
        "splits": [${shares.joinToString { it.json() }}]}"""

    private fun Pair<TestUser, Long>.json() = """{"userId": "${first.id}", "amount": $second}"""

    protected fun Group.add(
        by: TestUser,
        payers: List<Pair<TestUser, Long>>,
        shares: List<Pair<TestUser, Long>>,
    ): UUID = UUID.fromString(send(HttpMethod.POST, by, "/groups/$id/expenses", expenseBody(payers, shares)).ok().json.read("$.id"))

    protected fun Group.edit(
        by: TestUser,
        expense: UUID,
        body: String,
    ) = send(HttpMethod.PUT, by, "/groups/$id/expenses/$expense", body)

    protected fun Group.details(
        by: TestUser,
        expense: UUID,
    ): DocumentContext = send(HttpMethod.GET, by, "/groups/$id/expenses/$expense").ok().json

    protected fun Group.objectTo(
        by: TestUser,
        expense: UUID,
        version: Long = 1,
        reason: String = "I wasn't there",
    ) = send(HttpMethod.POST, by, "/groups/$id/expenses/$expense/objections", """{"reason": "$reason", "version": $version}""")

    protected fun Group.act(
        by: TestUser,
        expense: UUID,
        objection: UUID,
        action: String,
        body: String? = null,
    ) = send(HttpMethod.POST, by, "/groups/$id/expenses/$expense/objections/$objection/$action", body)

    protected fun Group.answer(
        by: TestUser,
        expense: UUID,
        objection: UUID,
        text: String = "You were",
    ) = act(by, expense, objection, "answer", """{"answer": "$text"}""")

    /** The person's open objection, or their last one. */
    protected fun objectionOf(
        person: TestUser,
        expense: UUID,
    ): UUID =
        jdbcTemplate.queryForObject(
            "SELECT id FROM expense_objections WHERE expense_id = ? AND user_id = ? ORDER BY ended_at IS NULL DESC, created_at DESC LIMIT 1",
            UUID::class.java,
            expense,
            person.id,
        )!!

    /** Records a payment that waits for [to] to confirm it. */
    protected fun Group.sendPayment(
        from: TestUser,
        to: TestUser,
        amount: Long,
    ): UUID {
        val payment = """{"recipientId": "${to.id}", "amount": $amount, "proofReference": "MOMO-1"}"""
        return UUID.fromString(send(HttpMethod.POST, from, "/groups/$id/settlements", payment).ok().json.read("$.id"))
    }

    protected fun Group.pay(
        from: TestUser,
        to: TestUser,
        amount: Long,
    ) {
        val settlement = sendPayment(from, to, amount)
        send(HttpMethod.POST, to, "/groups/$id/settlements/$settlement/confirm").ok()
    }

    protected fun Group.leave(person: TestUser) = send(HttpMethod.POST, person, "/groups/$id/leave")

    protected fun Group.balances(): Map<UUID, Long> = balanceService.deriveBalances(id).filterValues { it != 0L }

    /** The balances add up to zero, every query agrees on them, and nobody who left has one. */
    protected fun Group.assertConsistent(people: List<TestUser>) {
        val totals = balanceService.deriveTotals(id)
        val balances = totals.mapValues { it.value.balance }
        assertThat(balances.values.sum()).isZero()
        assertThat(totals.values.sumOf { it.paid }).isEqualTo(totals.values.sumOf { it.share })
        assertThat(totals.values.sumOf { it.paidOnHold }).isEqualTo(totals.values.sumOf { it.shareOnHold })
        assertThat(balanceService.findOnHold(id, people.first().id).sumOf { it.amount }).isEqualTo(totals.values.sumOf { it.paidOnHold })

        val fromDebts = mutableMapOf<UUID, Long>()
        balanceService.deriveRawBilateralBalances(id).forEach {
            fromDebts.merge(it.creditorId, it.amount, Long::plus)
            fromDebts.merge(it.debtorId, -it.amount, Long::plus)
        }
        assertThat(fromDebts.filterValues { it != 0L }).isEqualTo(balances.filterValues { it != 0L })

        val active =
            jdbcTemplate
                .queryForList("SELECT user_id FROM group_members WHERE group_id = ? AND status = 'ACTIVE'", UUID::class.java, id)
                .toSet()
        people.forEach {
            val balance = balances[it.id] ?: 0L
            assertThat(balanceService.getDerivedBalance(id, it.id)).isEqualTo(balance)
            assertThat(balanceService.deriveCallerBalances(it.id, listOf(id))[id] ?: 0L).isEqualTo(balance)
            if (it.id !in active) assertThat(balance).`as`("the balance of someone who left").isZero()
        }
    }
}
