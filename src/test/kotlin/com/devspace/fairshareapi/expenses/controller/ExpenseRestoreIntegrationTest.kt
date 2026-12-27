package com.devspace.fairshareapi.expenses.controller

import com.devspace.fairshareapi.expenses.balances.service.BalanceService
import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.groups.domain.GroupStatus
import com.devspace.fairshareapi.groups.domain.MemberStatus
import com.devspace.fairshareapi.notifications.shown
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
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Bringing a deleted expense back. */
class ExpenseRestoreIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var balanceService: BalanceService

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    // Ama is the admin; Kofi, Yaw and Esi are members
    private lateinit var ama: TestUser
    private lateinit var kofi: TestUser
    private lateinit var yaw: TestUser
    private lateinit var esi: TestUser
    private lateinit var outsider: TestUser
    private lateinit var group: Group

    private val expenses get() = "/api/v1/groups/${group.id}/expenses"

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        kofi = createUser("Kofi")
        yaw = createUser("Yaw")
        esi = createUser("Esi")
        outsider = createUser("Outsider")
        group = createGroup(ama, kofi, yaw, esi)
    }

    /** Repositories can't see deleted expenses, and other tests' cleanup would fail on them. */
    @AfterEach
    fun removeRowsOtherTestsCannotClean() {
        jdbcTemplate.update("DELETE FROM expenses WHERE group_id = ?", group.id)
    }

    @Test
    fun `restoring gives back the same expense and exactly the same balances`() {
        addExpense(ama, ama, ama to 500, yaw to 250)
        val id = addExpense(kofi, kofi, ama to 333, kofi to 333, yaw to 334)
        jdbcTemplate.update(
            """
            UPDATE expenses SET original_currency = 'EUR', original_amount = 900, exchange_rate = 1.1111111111,
                                rate_date = '2026-01-02'
            WHERE id = ?
            """.trimIndent(),
            id,
        )
        jdbcTemplate.update(
            "INSERT INTO expense_photos (id, expense_id, photo_key, added_by) VALUES (?, ?, 'expense-photos/kept.jpg', ?)",
            UUID.randomUUID(),
            id,
            kofi.id,
        )
        val balances = balances()
        val before = JsonPath.parse(body(get(ama, id)))
        delete(ama, id)
        assertThat(balances()).isNotEqualTo(balances)

        val restored = JsonPath.parse(body(restore(ama, id).andExpect { status { isOk() } }))

        assertThat(balances()).isEqualTo(balances)
        listOf(
            "id",
            "title",
            "payers",
            "splits",
            "groupAmount",
            "originalAmount",
            "originalCurrency",
            "exchangeRate",
            "rateDate",
            "expenseDate",
            "splitType",
            "createdBy.id",
            "createdAt",
        ).forEach { assertThat(restored.read<Any>("$.$it")).`as`(it).isEqualTo(before.read<Any>("$.$it")) }
        assertThat(restored.read<List<String>>("$.photos[*].addedBy.displayName")).containsExactly("Kofi")
        assertThat(restored.read<List<String>>("$.photos[*].url").single()).contains("expense-photos/kept.jpg")
        assertThat(restored.read<Boolean>("$.deleted")).isFalse()
        find(kofi, expenses).andExpect { jsonPath("$.page.totalElements") { value(2) } }
    }

    @Test
    fun `a restored expense no longer says it was deleted`() {
        val id = addExpense(kofi, kofi, kofi to 500, yaw to 500)
        delete(ama, id)

        restore(kofi, id).andExpect {
            status { isOk() }
            jsonPath("$.deletedBy") { value(null) }
            jsonPath("$.deletedAt") { value(null) }
        }
        find(yaw, "$expenses?includeDeleted=true").andExpect {
            jsonPath("$.content[0].deleted") { value(false) }
            jsonPath("$.content[0].deletedBy") { value(null) }
            jsonPath("$.content[0].deletedAt") { value(null) }
        }
    }

    @Test
    fun `whoever may delete it may restore it, and nobody else`() {
        val id = addExpense(kofi, kofi, kofi to 500, yaw to 500)
        delete(ama, id)

        restore(yaw, id).andExpect {
            status { isForbidden() }
            jsonPath("$.error.code") { value("ACCESS_DENIED") }
        }
        restore(outsider, id).andExpect { status { isForbidden() } }
        assertThat(isDeleted(id)).isTrue()

        restore(kofi, id).andExpect { status { isOk() } }
        delete(kofi, id)
        restore(ama, id).andExpect { status { isOk() } }
        assertThat(isDeleted(id)).isFalse()
    }

    @Test
    fun `an expense that isn't deleted is answered as it is, with nothing recorded`() {
        val id = addExpense(kofi, kofi, kofi to 500, yaw to 500)
        val before = body(get(ama, id))

        assertThat(body(restore(ama, id).andExpect { status { isOk() } })).isEqualTo(before)
        assertThat(recorded(id)).isEmpty()
        assertThat(notified(id)).isEmpty()
    }

    @Test
    fun `an expense that is missing or in another group is not found`() {
        val other = createGroup(ama, kofi)
        val id = addExpense(kofi, kofi, kofi to 500, yaw to 500)
        delete(ama, id)

        listOf("$expenses/${UUID.randomUUID()}", "/api/v1/groups/${other.id}/expenses/$id").forEach { path ->
            mockMvc.post("$path/restore") { header("Authorization", ama.bearer) }.andExpect {
                status { isNotFound() }
                jsonPath("$.error.code") { value("EXPENSE_NOT_FOUND") }
            }
        }
    }

    @Test
    fun `an expense in an archived group can't be restored`() {
        val id = addExpense(kofi, kofi, kofi to 500, yaw to 500)
        delete(ama, id)
        group.status = GroupStatus.ARCHIVED
        groupRepository.save(group)

        restore(ama, id).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("ARCHIVED_GROUP") }
        }
        assertThat(isDeleted(id)).isTrue()
    }

    @Test
    fun `it is refused, with their names, when people who left would have a balance again`() {
        val id = addExpense(kofi, ama, ama to 300, kofi to 300, yaw to 400)
        delete(ama, id)
        leave(yaw, MemberStatus.LEFT)
        leave(kofi, MemberStatus.REMOVED)

        restore(ama, id).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("FORMER_MEMBER_BALANCE") }
            jsonPath("$.error.message", containsString("Kofi, Yaw"))
        }
        assertThat(isDeleted(id)).isTrue()
        assertThat(recorded(id)).isEmpty()
    }

    @Test
    fun `it goes through when the balance of someone who left wouldn't change`() {
        // Kofi paid only his own share
        val id = addExpense(kofi, kofi, kofi to 500)
        delete(ama, id)
        leave(kofi, MemberStatus.LEFT)

        restore(ama, id).andExpect { status { isOk() } }
    }

    @Test
    fun `it is recorded once and the people in it are told, except whoever restored it`() {
        val id = addExpense(kofi, kofi, ama to 300, kofi to 300, yaw to 400)
        delete(ama, id)

        restore(ama, id).andExpect { status { isOk() } }
        restore(ama, id).andExpect { status { isOk() } }

        assertThat(recorded(id)).containsExactly(ama.id)
        find(ama, "/api/v1/groups/${group.id}/audit-logs?resourceType=EXPENSE").andExpect {
            jsonPath("$.content[0].action") { value("EXPENSE_RESTORED") }
            jsonPath("$.content[0].before.deletedAt") { isNotEmpty() }
            jsonPath("$.content[0].after.title") { value("Dinner") }
            jsonPath("$.content[0].after.amount") { value(1000) }
        }
        // Esi is in the group but not in the expense
        assertThat(notified(id)).containsExactlyInAnyOrder(
            kofi.id to "Ama restored Dinner|It's USD 10.00",
            yaw.id to "Ama restored Dinner|It's USD 10.00",
        )
    }

    @Test
    fun `restoring from several requests at once changes balances once`() {
        val id = addExpense(kofi, kofi, ama to 300, kofi to 300, yaw to 400)
        val balances = balances()
        delete(ama, id)
        val requests = 6
        val ready = CountDownLatch(requests)
        val go = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(requests)
        val results =
            (1..requests).map { n ->
                pool.submit<Int> {
                    ready.countDown()
                    go.await()
                    restore(if (n % 2 == 0) ama else kofi, id).andReturn().response.status
                }
            }
        ready.await()
        go.countDown()
        val answers = results.map { it.get(30, TimeUnit.SECONDS) }
        pool.shutdown()

        assertThat(answers).containsOnly(200)
        assertThat(balances()).isEqualTo(balances)
        assertThat(recorded(id)).hasSize(1)
    }

    private fun restore(
        caller: TestUser,
        id: UUID,
    ): ResultActionsDsl = mockMvc.post("$expenses/$id/restore") { header("Authorization", caller.bearer) }

    private fun get(
        caller: TestUser,
        id: UUID,
    ): ResultActionsDsl = find(caller, "$expenses/$id")

    private fun find(
        caller: TestUser,
        path: String,
    ): ResultActionsDsl = mockMvc.get(path) { header("Authorization", caller.bearer) }

    private fun delete(
        caller: TestUser,
        id: UUID,
    ) {
        mockMvc.delete("$expenses/$id") { header("Authorization", caller.bearer) }.andExpect { status { isNoContent() } }
    }

    private fun body(answer: ResultActionsDsl): String = answer.andReturn().response.contentAsString

    private fun balances(): List<Long> = listOf(ama, kofi, yaw, esi).map { balanceService.getDerivedBalance(group.id, it.id) }

    private fun isDeleted(id: UUID): Boolean =
        jdbcTemplate.queryForObject("SELECT deleted_at IS NOT NULL FROM expenses WHERE id = ?", Boolean::class.java, id)!!

    /** Who is recorded as restoring it. */
    private fun recorded(id: UUID): List<UUID?> =
        jdbcTemplate.queryForList(
            "SELECT actor_id FROM audit_logs WHERE action = 'EXPENSE_RESTORED' AND resource_id = ?",
            UUID::class.java,
            id,
        )

    private fun notified(id: UUID): List<Pair<UUID, String>> =
        jdbcTemplate.query(
            "SELECT user_id, ${shown("title")} || '|' || ${shown("body")} AS says FROM notifications " +
                "WHERE type = 'EXPENSE_RESTORED' AND resource_id = ?",
            { row, _ -> row.getObject("user_id", UUID::class.java) to row.getString("says") },
            id,
        )

    private fun leave(
        member: TestUser,
        status: MemberStatus,
    ) {
        val membership = groupMemberRepository.findByGroupIdAndUserIdAndStatus(group.id, member.id, MemberStatus.ACTIVE)!!
        membership.status = status
        membership.leftAt = Instant.now()
        groupMemberRepository.save(membership)
    }

    private fun addExpense(
        paidBy: TestUser,
        by: TestUser,
        vararg shares: Pair<TestUser, Int>,
    ): UUID {
        val amount = shares.sumOf { it.second }
        val splits = shares.joinToString(",") { (user, share) -> """{"userId":"${user.id}","amount":$share}""" }
        val answer =
            mockMvc
                .post(expenses) {
                    header("Authorization", by.bearer)
                    contentType = MediaType.APPLICATION_JSON
                    content =
                        """
                        {"title": "Dinner", "amount": $amount, "expenseDate": "${LocalDate.now(ZoneOffset.UTC)}",
                         "payers": [{"userId":"${paidBy.id}","amount":$amount}], "splitType": "EXACT", "splits": [$splits]}
                        """.trimIndent()
                }.andExpect { status { isCreated() } }
        return UUID.fromString(JsonPath.read(body(answer), "$.id"))
    }
}
