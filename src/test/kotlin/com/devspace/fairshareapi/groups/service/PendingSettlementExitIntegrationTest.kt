package com.devspace.fairshareapi.groups.service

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
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.post
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

/**
 * No one leaves, or is removed from, a group while a pending settlement names them (FS-070); otherwise it
 * could never be resolved. Pending settlements don't count in a balance, so this only matters once the
 * balance has reached zero some other way, here by deleting the expense the settlement was for.
 */
class PendingSettlementExitIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    // A USD group: Ama is the admin; Kofi, Yaw and Esi are members
    private lateinit var ama: TestUser
    private lateinit var kofi: TestUser
    private lateinit var yaw: TestUser
    private lateinit var esi: TestUser
    private lateinit var group: Group

    private val today = LocalDate.now(ZoneOffset.UTC)

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        kofi = createUser("Kofi")
        yaw = createUser("Yaw")
        esi = createUser("Esi")
        group = createGroup(ama, kofi, yaw, esi)
    }

    /** Other suites' cleanup knows nothing of settlements, so this test removes its own rows. */
    @AfterEach
    fun tearDown() {
        transactionTemplate.executeWithoutResult {
            jdbcTemplate.update("DELETE FROM settlements WHERE group_id = ?", group.id)
            jdbcTemplate.update("DELETE FROM expenses WHERE group_id = ?", group.id)
        }
    }

    @Test
    fun `a payer with a pending settlement can't leave`() {
        staleSettlements(kofi to yaw)

        leave(kofi).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("PENDING_SETTLEMENTS") }
            jsonPath("$.error.message", containsString("1 pending settlement"))
        }
        assertThat(memberStatus(kofi)).isEqualTo("ACTIVE")
    }

    @Test
    fun `a recipient with a pending settlement can't leave`() {
        staleSettlements(kofi to yaw)

        leave(yaw).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("PENDING_SETTLEMENTS") }
        }
        assertThat(memberStatus(yaw)).isEqualTo("ACTIVE")
    }

    @Test
    fun `a member with pending settlements can't be removed`() {
        staleSettlements(kofi to yaw, kofi to esi)

        remove(kofi).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("PENDING_SETTLEMENTS") }
            jsonPath("$.error.message", containsString("2 pending settlements"))
        }
        assertThat(memberStatus(kofi)).isEqualTo("ACTIVE")
    }

    @Test
    fun `a member can leave once their settlement is cancelled or disputed`() {
        val (cancelled, disputed) = staleSettlements(kofi to yaw, esi to yaw)

        act(kofi, cancelled, "cancel").andExpect { status { isOk() } }
        leave(kofi).andExpect { status { isNoContent() } }

        leave(yaw).andExpect { jsonPath("$.error.code") { value("PENDING_SETTLEMENTS") } }
        act(yaw, disputed, "dispute", """{"reason": "Never arrived"}""").andExpect { status { isOk() } }
        leave(yaw).andExpect { status { isNoContent() } }
        remove(esi).andExpect { status { isNoContent() } }
    }

    @Test
    fun `a confirmed settlement that clears the balance lets the payer leave`() {
        addExpense(paidBy = yaw, owedBy = kofi)
        val id = startSettlement(kofi, yaw)

        // The balance is checked first: the payment is not counted until Yaw confirms it
        leave(kofi).andExpect { jsonPath("$.error.code") { value("UNSETTLED_BALANCE") } }

        act(yaw, id, "confirm").andExpect { status { isOk() } }
        leave(kofi).andExpect { status { isNoContent() } }
    }

    @Test
    fun `a settlement between two other people blocks no one else`() {
        staleSettlements(kofi to yaw)

        leave(esi).andExpect { status { isNoContent() } }
    }

    /**
     * Pending settlements, each from a payer to a recipient, left over after the expenses behind them were
     * deleted. All are started before any expense goes, since pending settlements count against the limit.
     */
    private fun staleSettlements(vararg pairs: Pair<TestUser, TestUser>): List<UUID> {
        val expenses = pairs.map { (payer, recipient) -> addExpense(paidBy = recipient, owedBy = payer) }
        val settlements = pairs.map { (payer, recipient) -> startSettlement(payer, recipient) }
        expenses.forEach {
            mockMvc
                .delete("/api/v1/groups/${group.id}/expenses/$it") { header("Authorization", ama.bearer) }
                .andExpect { status { is2xxSuccessful() } }
        }
        return settlements
    }

    /** [paidBy] pays 600 for dinner, half of it [owedBy]'s share. */
    private fun addExpense(
        paidBy: TestUser,
        owedBy: TestUser,
    ): UUID =
        idOf(
            mockMvc.post("/api/v1/groups/${group.id}/expenses") {
                header("Authorization", ama.bearer)
                contentType = MediaType.APPLICATION_JSON
                content =
                    """
                    {"title": "Dinner", "amount": 600, "expenseDate": "$today",
                     "payers": [{"userId":"${paidBy.id}"}], "splitType": "EXACT",
                     "splits": [{"userId":"${paidBy.id}","amount":300}, {"userId":"${owedBy.id}","amount":300}]}
                    """.trimIndent()
            },
        )

    private fun startSettlement(
        payer: TestUser,
        recipient: TestUser,
    ): UUID =
        idOf(
            mockMvc.post("/api/v1/groups/${group.id}/settlements") {
                header("Authorization", payer.bearer)
                contentType = MediaType.APPLICATION_JSON
                content = """{"recipientId": "${recipient.id}", "amount": 300, "proofReference": "MOMO-123"}"""
            },
        )

    private fun act(
        caller: TestUser,
        settlementId: UUID,
        action: String,
        body: String? = null,
    ): ResultActionsDsl =
        mockMvc.post("/api/v1/groups/${group.id}/settlements/$settlementId/$action") {
            header("Authorization", caller.bearer)
            body?.let {
                contentType = MediaType.APPLICATION_JSON
                content = it
            }
        }

    private fun leave(caller: TestUser): ResultActionsDsl =
        mockMvc.post("/api/v1/groups/${group.id}/leave") { header("Authorization", caller.bearer) }

    private fun remove(member: TestUser): ResultActionsDsl =
        mockMvc.delete("/api/v1/groups/${group.id}/members/${member.id}") { header("Authorization", ama.bearer) }

    private fun idOf(result: ResultActionsDsl): UUID =
        UUID.fromString(
            JsonPath.read(
                result
                    .andExpect { status { isCreated() } }
                    .andReturn()
                    .response.contentAsString,
                "$.id",
            ),
        )

    private fun memberStatus(member: TestUser): String =
        jdbcTemplate.queryForObject(
            "SELECT status FROM group_members WHERE group_id = ? AND user_id = ?",
            String::class.java,
            group.id,
            member.id,
        )!!
}
