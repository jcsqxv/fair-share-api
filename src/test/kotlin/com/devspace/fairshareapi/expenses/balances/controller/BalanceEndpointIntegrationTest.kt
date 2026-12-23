package com.devspace.fairshareapi.expenses.balances.controller

import com.devspace.fairshareapi.expenses.balances.service.BalanceService
import com.devspace.fairshareapi.expenses.balances.service.DebtSimplification
import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.groups.domain.GroupMember
import com.devspace.fairshareapi.groups.domain.MemberRole
import com.devspace.fairshareapi.groups.domain.MemberStatus
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import com.jayway.jsonpath.JsonPath
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

/** The group's balances and simplified payments, and one member's balance with another (FS-031). */
class BalanceEndpointIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var balanceService: BalanceService

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    // A USD group: Ama is the admin; Kofi, Yaw and Esi are members
    private lateinit var ama: TestUser
    private lateinit var kofi: TestUser
    private lateinit var yaw: TestUser
    private lateinit var esi: TestUser
    private lateinit var outsider: TestUser
    private lateinit var group: Group

    private val today = LocalDate.now(ZoneOffset.UTC)

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        kofi = createUser("Kofi")
        yaw = createUser("Yaw")
        esi = createUser("Esi")
        outsider = createUser("Outsider")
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
    fun `a group with nothing spent has no balances`() {
        summary(ama).andExpect {
            status { isOk() }
            jsonPath("$.groupId") { value(group.id.toString()) }
            jsonPath("$.currency") { value("USD") }
            jsonPath("$.totalOwed") { value(0) }
            jsonPath("$.totalOwing") { value(0) }
            jsonPath("$.raw.length()") { value(0) }
            jsonPath("$.simplified.length()") { value(0) }
        }
    }

    @Test
    fun `a member who owes sees what they owe`() {
        addExpense(paidBy = listOf(ama to 900), shares = listOf(ama to 300, kofi to 300, yaw to 300))

        val json = summaryJson(kofi)

        assertThat(JsonPath.read<Any>(json, "$.totalOwed")).isEqualTo(0)
        assertThat(JsonPath.read<Any>(json, "$.totalOwing")).isEqualTo(300)
        assertThat(JsonPath.read<List<Map<String, Any>>>(json, "$.raw")).containsExactlyInAnyOrder(
            raw(kofi, ama, 300),
            raw(yaw, ama, 300),
        )
    }

    @Test
    fun `a member who is owed sees what they are owed`() {
        addExpense(paidBy = listOf(ama to 900), shares = listOf(ama to 300, kofi to 300, yaw to 300))

        val json = summaryJson(ama)

        assertThat(JsonPath.read<Any>(json, "$.totalOwed")).isEqualTo(600)
        assertThat(JsonPath.read<Any>(json, "$.totalOwing")).isEqualTo(0)
        assertThat(JsonPath.read<List<Map<String, Any>>>(json, "$.simplified")).containsExactlyInAnyOrder(
            simplified(kofi, ama, 300),
            simplified(yaw, ama, 300),
        )
    }

    @Test
    fun `the summary matches the derived debts and the simplified payments`() {
        // Kofi and Yaw pay the rent between them; Ama pays for dinner; Yaw has paid Kofi back 100
        addExpense(paidBy = listOf(kofi to 700, yaw to 300), shares = listOf(ama to 334, kofi to 333, yaw to 333))
        addExpense(paidBy = listOf(ama to 1200), shares = listOf(ama to 600, esi to 600))
        addSettlement(from = yaw, to = kofi, amount = 100)

        val json = summaryJson(esi)

        assertThat(JsonPath.read<Any>(json, "$.totalOwing")).isEqualTo(600)
        val expectedRaw =
            balanceService.deriveRawBilateralBalances(group.id).map { raw(user(it.debtorId), user(it.creditorId), it.amount) }
        assertThat(JsonPath.read<List<Map<String, Any>>>(json, "$.raw")).containsExactlyElementsOf(expectedRaw)
        val expectedSimplified =
            DebtSimplification
                .simplify(balanceService.deriveBalances(group.id))
                .map { simplified(user(it.payerId), user(it.recipientId), it.amount) }
        assertThat(JsonPath.read<List<Map<String, Any>>>(json, "$.simplified")).containsExactlyElementsOf(expectedSimplified)
        assertThat(expectedSimplified).isNotEmpty()
    }

    @Test
    fun `a positive amount means the caller owes the other member`() {
        addExpense(paidBy = listOf(ama to 900), shares = listOf(ama to 300, kofi to 300, yaw to 300))

        val json = bilateralJson(kofi, ama.id)

        assertThat(JsonPath.read<String>(json, "$.fromUserId")).isEqualTo(kofi.id.toString())
        assertThat(JsonPath.read<String>(json, "$.toUserId")).isEqualTo(ama.id.toString())
        assertThat(JsonPath.read<Any>(json, "$.amount")).isEqualTo(300)
        assertThat(JsonPath.read<String>(json, "$.currency")).isEqualTo("USD")
    }

    @Test
    fun `a negative amount means the other member owes the caller`() {
        addExpense(paidBy = listOf(ama to 900), shares = listOf(ama to 300, kofi to 300, yaw to 300))

        assertThat(JsonPath.read<Any>(bilateralJson(ama, kofi.id), "$.amount")).isEqualTo(-300)
    }

    @Test
    fun `members who owe each other nothing are even`() {
        addExpense(paidBy = listOf(ama to 900), shares = listOf(ama to 300, kofi to 300, yaw to 300))

        assertThat(JsonPath.read<Any>(bilateralJson(kofi, yaw.id), "$.amount")).isEqualTo(0)
    }

    @Test
    fun `a settlement reduces what the caller owes`() {
        addExpense(paidBy = listOf(ama to 900), shares = listOf(ama to 300, kofi to 300, yaw to 300))
        addSettlement(from = kofi, to = ama, amount = 100)

        assertThat(JsonPath.read<Any>(bilateralJson(kofi, ama.id), "$.amount")).isEqualTo(200)
    }

    @Test
    fun `a former member's debts can still be looked up`() {
        // Kofi owes Ama 300 and Yaw owes Kofi 300, so Kofi's balance is zero and Kofi can leave
        addExpense(paidBy = listOf(ama to 300), shares = listOf(kofi to 300))
        addExpense(paidBy = listOf(kofi to 300), shares = listOf(yaw to 300))
        setStatus(kofi, MemberStatus.LEFT)

        assertThat(JsonPath.read<Any>(bilateralJson(ama, kofi.id), "$.amount")).isEqualTo(-300)
        assertThat(JsonPath.read<List<Map<String, Any>>>(summaryJson(ama), "$.raw")).contains(raw(kofi, ama, 300))
    }

    @Test
    fun `someone who was never in the group is not found`() {
        groupMemberRepository.save(
            GroupMember(group = group, user = outsider.user, role = MemberRole.MEMBER, status = MemberStatus.INVITED),
        )

        listOf(outsider.id, UUID.randomUUID()).forEach { userId ->
            bilateral(ama, userId).andExpect {
                status { isNotFound() }
                jsonPath("$.error.code") { value("MEMBER_NOT_FOUND") }
            }
        }
    }

    @Test
    fun `asking for your balance with yourself is refused`() {
        bilateral(ama, ama.id).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("BUSINESS_RULE_VIOLATION") }
        }
    }

    @Test
    fun `only active members can see balances`() {
        setStatus(esi, MemberStatus.LEFT)

        listOf(outsider, esi).forEach { caller ->
            summary(caller).andExpect {
                status { isForbidden() }
                jsonPath("$.error.code") { value("ACCESS_DENIED") }
            }
            bilateral(caller, ama.id).andExpect { status { isForbidden() } }
        }
        mockMvc.get("/api/v1/groups/${UUID.randomUUID()}/balances") { header("Authorization", ama.bearer) }.andExpect {
            status { isForbidden() }
        }
    }

    private fun summary(caller: TestUser): ResultActionsDsl =
        mockMvc.get("/api/v1/groups/${group.id}/balances") { header("Authorization", caller.bearer) }

    private fun summaryJson(caller: TestUser): String =
        summary(caller)
            .andExpect { status { isOk() } }
            .andReturn()
            .response.contentAsString

    private fun bilateral(
        caller: TestUser,
        userId: UUID,
    ): ResultActionsDsl = mockMvc.get("/api/v1/groups/${group.id}/balances/$userId") { header("Authorization", caller.bearer) }

    private fun bilateralJson(
        caller: TestUser,
        userId: UUID,
    ): String =
        bilateral(caller, userId)
            .andExpect { status { isOk() } }
            .andReturn()
            .response.contentAsString

    // Whole numbers come back from JsonPath as Integer; a decimal like 300.00 would come back as Double
    private fun raw(
        from: TestUser,
        to: TestUser,
        amount: Long,
    ): Map<String, Any> =
        mapOf(
            "fromUserId" to from.id.toString(),
            "fromDisplayName" to from.user.displayName,
            "toUserId" to to.id.toString(),
            "toDisplayName" to to.user.displayName,
            "amount" to amount.toInt(),
        )

    private fun simplified(
        payer: TestUser,
        recipient: TestUser,
        amount: Long,
    ): Map<String, Any> =
        mapOf(
            "payerUserId" to payer.id.toString(),
            "payerDisplayName" to payer.user.displayName,
            "recipientUserId" to recipient.id.toString(),
            "recipientDisplayName" to recipient.user.displayName,
            "amount" to amount.toInt(),
        )

    private fun user(id: UUID): TestUser = listOf(ama, kofi, yaw, esi).single { it.id == id }

    private fun addExpense(
        paidBy: List<Pair<TestUser, Long>>,
        shares: List<Pair<TestUser, Long>>,
    ) {
        val payers = paidBy.joinToString(",") { (user, paid) -> """{"userId":"${user.id}","amount":$paid}""" }
        val splits = shares.joinToString(",") { (user, share) -> """{"userId":"${user.id}","amount":$share}""" }
        mockMvc
            .post("/api/v1/groups/${group.id}/expenses") {
                header("Authorization", ama.bearer)
                contentType = MediaType.APPLICATION_JSON
                content =
                    """
                    {"title": "Rent", "amount": ${shares.sumOf { it.second }}, "expenseDate": "$today",
                     "payers": [$payers], "splitType": "EXACT", "splits": [$splits]}
                    """.trimIndent()
            }.andExpect { status { isCreated() } }
    }

    private fun addSettlement(
        from: TestUser,
        to: TestUser,
        amount: Long,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO settlements (id, group_id, payer_id, recipient_id, amount, status, proof_type, proof_reference, resolved_at)
            VALUES (?, ?, ?, ?, ?, 'CONFIRMED', 'TRANSACTION_REFERENCE', 'test', now())
            """.trimIndent(),
            UUID.randomUUID(),
            group.id,
            from.id,
            to.id,
            amount,
        )
    }

    // left_at is set from joined_at so the database clock can't put it before the join (see #126)
    private fun setStatus(
        member: TestUser,
        status: MemberStatus,
    ) {
        jdbcTemplate.update(
            "UPDATE group_members SET status = ?, left_at = joined_at WHERE group_id = ? AND user_id = ?",
            status.name,
            group.id,
            member.id,
        )
    }
}
