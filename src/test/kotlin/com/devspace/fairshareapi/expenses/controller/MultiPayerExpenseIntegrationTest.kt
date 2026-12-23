package com.devspace.fairshareapi.expenses.controller

import com.devspace.fairshareapi.currencies.dto.ExchangeRateResponse
import com.devspace.fairshareapi.currencies.service.ExchangeRateService
import com.devspace.fairshareapi.expenses.balances.service.BalanceService
import com.devspace.fairshareapi.expenses.balances.service.PairBalance
import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.groups.domain.MemberStatus
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import com.jayway.jsonpath.JsonPath
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.containsInAnyOrder
import org.hamcrest.Matchers.containsString
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

/** Several people paying towards one expense, and the shorthand for everyone paying their own share (FS-066). */
class MultiPayerExpenseIntegrationTest : ApiSecurityTestBase() {
    @MockitoBean
    private lateinit var exchangeRateService: ExchangeRateService

    @Autowired
    private lateinit var balanceService: BalanceService

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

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

    /** Repositories can't see soft-deleted expenses, and other tests' cleanup would fail on them. */
    @AfterEach
    fun removeRowsOtherTestsCannotClean() {
        jdbcTemplate.update("DELETE FROM expenses WHERE deleted_at IS NOT NULL")
    }

    @Test
    fun `several people can pay towards one bill`() {
        val response =
            add(ama, body(amount = 900, payers = listOf(ama to 600L, kofi to 300L), shares = listOf(ama to 100, kofi to 200, yaw to 600)))
                .andExpect {
                    status { isCreated() }
                    jsonPath("$.payers[*].userId", containsInAnyOrder(ama.id.toString(), kofi.id.toString()))
                    jsonPath("$.payers[?(@.userId == '${ama.id}')].groupAmount", contains(600))
                    jsonPath("$.payers[?(@.userId == '${kofi.id}')].originalAmount", contains(300))
                    jsonPath("$.payers[?(@.userId == '${kofi.id}')].displayName", contains("Kofi"))
                }.andReturn()
        val id = idOf(response.response.contentAsString)

        get(ama, id).andExpect {
            status { isOk() }
            jsonPath("$.payers.length()") { value(2) }
            jsonPath("$.payerId") { doesNotExist() }
        }
        assertThat(balanceService.deriveBalances(group.id))
            .isEqualTo(mapOf(ama.id to 500L, kofi.id to 100L, yaw.id to -600L))
        assertThat(balanceService.deriveRawBilateralBalances(group.id))
            .containsExactlyInAnyOrder(PairBalance(yaw.id, ama.id, 500), PairBalance(yaw.id, kofi.id, 100))
    }

    @Test
    fun `a payer doesn't have to share the bill`() {
        add(ama, body(amount = 1000, payers = listOf(esi to 700L, kofi to 300L), shares = listOf(ama to 500, kofi to 500)))
            .andExpect { status { isCreated() } }

        assertThat(balanceService.deriveBalances(group.id))
            .isEqualTo(mapOf(ama.id to -500L, kofi.id to -200L, esi.id to 700L))
        assertThat(balanceService.deriveRawBilateralBalances(group.id))
            .containsExactlyInAnyOrder(PairBalance(ama.id, esi.id, 500), PairBalance(kofi.id, esi.id, 200))
    }

    @Test
    fun `a single payer's amount can be left out and means the whole bill`() {
        add(ama, body(amount = 900, payers = listOf(kofi to null))).andExpect {
            status { isCreated() }
            jsonPath("$.payers[0].userId") { value(kofi.id.toString()) }
            jsonPath("$.payers[0].groupAmount") { value(900) }
        }
        add(ama, body(amount = 900, payers = listOf(kofi to 900L))).andExpect { status { isCreated() } }
    }

    @Test
    fun `payer amounts that are missing, wrong or repeated are refused`() {
        val cases =
            mapOf(
                listOf(kofi to 800L) to "equal the expense amount",
                listOf(ama to 600L, kofi to 200L) to "add up to the expense amount",
                listOf(ama to 600L, kofi to null) to "amount is required for each payer",
                listOf(ama to 450L, ama to 450L) to "listed more than once",
                listOf(ama to 600L, outsider to 300L) to "active member",
            )
        cases.forEach { (payers, message) ->
            add(ama, body(amount = 900, payers = payers)).andExpect {
                status { isBadRequest() }
                jsonPath("$.error.code") { value("BUSINESS_RULE_VIOLATION") }
                jsonPath("$.error.message", containsString(message))
            }
        }
        add(ama, body(amount = 900, payers = listOf(ama to 900L, kofi to 0L))).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("VALIDATION_ERROR") }
        }
        assertThat(expenseCount()).isZero()
    }

    @Test
    fun `the request must say who paid, one way only`() {
        listOf(
            body(amount = 900, payers = emptyList()) to "At least one payer",
            body(amount = 900, payers = null) to "Say who paid",
            body(amount = 900, payers = listOf(ama to null), eachPaidOwnShare = true) to "not both",
        ).forEach { (request, message) ->
            add(ama, request).andExpect {
                status { isBadRequest() }
                jsonPath("$.error.message", containsString(message))
            }
        }
        assertThat(expenseCount()).isZero()
    }

    @Test
    fun `when everyone paid their own share, nobody owes anybody`() {
        val response =
            add(ama, body(amount = 1000, payers = null, eachPaidOwnShare = true, shares = listOf(ama to null, kofi to null, yaw to null)))
                .andExpect {
                    status { isCreated() }
                    jsonPath("$.payers.length()") { value(3) }
                    jsonPath("$.payers[?(@.userId == '${ama.id}')].groupAmount", contains(334))
                    jsonPath("$.payers[?(@.userId == '${kofi.id}')].groupAmount", contains(333))
                }.andReturn()
        val payers = JsonPath.read<List<Map<String, Any>>>(response.response.contentAsString, "$.payers")
        val splits = JsonPath.read<List<Map<String, Any>>>(response.response.contentAsString, "$.splits")
        assertThat(payers.associate { it["userId"] to it["groupAmount"] })
            .isEqualTo(splits.associate { it["userId"] to it["groupAmount"] })

        assertThat(balanceService.deriveBalances(group.id).values).containsOnly(0L)
        assertThat(balanceService.deriveRawBilateralBalances(group.id)).isEmpty()
    }

    @Test
    fun `payers in another currency are converted so they add up exactly to the converted bill`() {
        stubRate("EUR", "1.0857")

        add(ama, body(amount = 1001, currency = "EUR", payers = listOf(ama to 333L, kofi to 668L))).andExpect {
            status { isCreated() }
            jsonPath("$.groupAmount") { value(1087) }
            jsonPath("$.payers[?(@.userId == '${ama.id}')].originalAmount", contains(333))
            jsonPath("$.payers[?(@.userId == '${ama.id}')].groupAmount", contains(362))
            jsonPath("$.payers[?(@.userId == '${kofi.id}')].groupAmount", contains(725))
        }

        stubRate("EUR", "1.0857")
        add(ama, body(amount = 1001, currency = "EUR", payers = null, eachPaidOwnShare = true)).andExpect { status { isCreated() } }
        assertThat(balanceService.deriveBalances(group.id).values.sum()).isZero()
    }

    @Test
    fun `an edit can change who paid, and the money moves with it`() {
        val id = addId(ama, body(amount = 900, payers = listOf(ama to null)))

        edit(ama, id, body(amount = 900, payers = listOf(kofi to 450L, yaw to 450L))).andExpect {
            status { isOk() }
            jsonPath("$.payers[*].userId", containsInAnyOrder(kofi.id.toString(), yaw.id.toString()))
        }

        assertThat(payerRows(id).map { it["user_id"] }).containsExactlyInAnyOrder(kofi.id, yaw.id)
        assertThat(balanceService.deriveBalances(group.id))
            .isEqualTo(mapOf(ama.id to -300L, kofi.id to 150L, yaw.id to 150L))
    }

    @Test
    fun `an edit with the same payers and shares keeps their rows`() {
        val request = body(amount = 900, payers = listOf(ama to 600L, kofi to 300L))
        val id = addId(ama, request)
        val before = payerRows(id).map { it["id"] }

        edit(ama, id, request.replace("Dinner", "Team dinner")).andExpect { status { isOk() } }

        assertThat(payerRows(id).map { it["id"] }).containsExactlyInAnyOrderElementsOf(before)
    }

    @Test
    fun `switching an edit to the shorthand makes each person's payment their share`() {
        val id = addId(ama, body(amount = 900, payers = listOf(ama to null)))

        edit(ama, id, body(amount = 900, payers = null, eachPaidOwnShare = true)).andExpect { status { isOk() } }

        assertThat(balanceService.deriveBalances(group.id).values).containsOnly(0L)
    }

    @Test
    fun `an edit can't change what a former member paid`() {
        val id =
            addId(
                ama,
                body(
                    amount = 900,
                    payers = listOf(ama to 600L, kofi to 300L),
                    shares =
                        listOf(
                            ama to 300,
                            kofi to 300,
                            yaw to 300,
                        ),
                ),
            )
        setStatus(kofi, MemberStatus.LEFT)

        edit(ama, id, body(amount = 900, payers = listOf(ama to 900L), shares = listOf(ama to 300, kofi to 300, yaw to 300)))
            .andExpect {
                status { isBadRequest() }
                jsonPath("$.error.message", containsString("Kofi"))
            }

        // Kofi can stay a payer as long as what he paid minus his share doesn't change
        edit(
            ama,
            id,
            body(
                title = "Lunch",
                amount = 900,
                payers = listOf(ama to 600L, kofi to 300L),
                shares =
                    listOf(
                        ama to 300,
                        kofi to 300,
                        yaw to 300,
                    ),
            ),
        ).andExpect { status { isOk() } }
    }

    @Test
    fun `the list filter finds expenses anyone paid part of, and can't sort by payer`() {
        val shared = addId(ama, body(amount = 900, payers = listOf(ama to 600L, kofi to 300L)))
        addId(ama, body(amount = 500, payers = listOf(ama to null)))

        mockMvc
            .get("/api/v1/groups/${group.id}/expenses?payerId=${kofi.id}") { header("Authorization", ama.bearer) }
            .andExpect {
                status { isOk() }
                jsonPath("$.content[*].id", contains(shared.toString()))
                jsonPath("$.content[0].payers.length()") { value(2) }
            }
        mockMvc
            .get("/api/v1/groups/${group.id}/expenses?sort=payerId") { header("Authorization", ama.bearer) }
            .andExpect {
                status { isBadRequest() }
                jsonPath("$.error.code") { value("INVALID_SORT") }
            }
    }

    @Test
    fun `any payer can change the receipt, but other members can't`() {
        val id = addId(ama, body(amount = 900, payers = listOf(ama to 600L, kofi to 300L)))

        removeReceipt(kofi, id).andExpect { status { isNoContent() } }
        removeReceipt(yaw, id).andExpect {
            status { isForbidden() }
            jsonPath("$.error.code") { value("ACCESS_DENIED") }
        }
    }

    @Test
    fun `adding notifies the payers and participants, but not whoever added it or anyone else`() {
        val id = addId(ama, body(amount = 900, payers = listOf(ama to 600L, kofi to 300L), shares = listOf(ama to 450, yaw to 450)))

        assertThat(notified(id)).containsExactlyInAnyOrder(kofi.id, yaw.id)
    }

    @Test
    fun `an expense only the person adding it is on notifies nobody`() {
        val id = addId(ama, body(amount = 900, payers = listOf(ama to null), shares = listOf(ama to null)))

        assertThat(notified(id)).isEmpty()
    }

    @Test
    fun `editing and deleting notify every payer`() {
        val id = addId(ama, body(amount = 900, payers = listOf(ama to 600L, kofi to 300L), shares = listOf(ama to 900)))
        jdbcTemplate.update("DELETE FROM notifications WHERE resource_id = ?", id)

        edit(ama, id, body(title = "Lunch", amount = 900, payers = listOf(ama to 600L, kofi to 300L), shares = listOf(ama to 900)))
            .andExpect { status { isOk() } }
        mockMvc
            .delete("/api/v1/groups/${group.id}/expenses/$id") { header("Authorization", ama.bearer) }
            .andExpect { status { isNoContent() } }

        assertThat(notified(id)).containsExactly(kofi.id, kofi.id)
    }

    @Test
    fun `the audit log records who paid`() {
        val id = addId(ama, body(amount = 900, payers = listOf(ama to 600L, kofi to 300L)))
        edit(ama, id, body(amount = 900, payers = listOf(kofi to null))).andExpect { status { isOk() } }

        val created =
            jdbcTemplate.queryForObject(
                "SELECT jsonb_array_length(\"after\" -> 'payers') FROM audit_logs WHERE action = 'EXPENSE_CREATED' AND resource_id = ?",
                Int::class.java,
                id,
            )
        val updated =
            jdbcTemplate.queryForMap(
                """
                SELECT jsonb_array_length("before" -> 'payers') AS before_payers, "after" -> 'payers' -> 0 ->> 'userId' AS after_payer
                FROM audit_logs WHERE action = 'EXPENSE_UPDATED' AND resource_id = ?
                """.trimIndent(),
                id,
            )
        assertThat(created).isEqualTo(2)
        assertThat(updated["before_payers"]).isEqualTo(2)
        assertThat(updated["after_payer"]).isEqualTo(kofi.id.toString())
    }

    private fun body(
        amount: Long,
        payers: List<Pair<TestUser, Long?>>?,
        shares: List<Pair<TestUser, Long?>> = listOf(ama to null, kofi to null, yaw to null),
        eachPaidOwnShare: Boolean? = null,
        title: String = "Dinner",
        currency: String? = null,
    ): String {
        val exact = shares.any { it.second != null }
        val fields =
            listOfNotNull(
                "\"title\": \"$title\"",
                "\"amount\": $amount",
                currency?.let { "\"currency\": \"$it\"" },
                payers?.let { list ->
                    "\"payers\": [" +
                        list.joinToString(",") { (user, paid) ->
                            if (paid == null) """{"userId":"${user.id}"}""" else """{"userId":"${user.id}","amount":$paid}"""
                        } + "]"
                },
                eachPaidOwnShare?.let { "\"eachPaidOwnShare\": $it" },
                "\"expenseDate\": \"$today\"",
                "\"splitType\": \"${if (exact) "EXACT" else "EQUAL"}\"",
                "\"splits\": [" +
                    shares.joinToString(",") { (user, share) ->
                        if (share == null) """{"userId":"${user.id}"}""" else """{"userId":"${user.id}","amount":$share}"""
                    } + "]",
            )
        return fields.joinToString(",\n", "{\n", "\n}")
    }

    private fun add(
        caller: TestUser,
        body: String,
    ): ResultActionsDsl =
        mockMvc.post("/api/v1/groups/${group.id}/expenses") {
            header("Authorization", caller.bearer)
            contentType = MediaType.APPLICATION_JSON
            content = body
        }

    private fun addId(
        caller: TestUser,
        body: String,
    ): UUID =
        idOf(
            add(caller, body)
                .andExpect { status { isCreated() } }
                .andReturn()
                .response.contentAsString,
        )

    private fun edit(
        caller: TestUser,
        id: UUID,
        body: String,
    ): ResultActionsDsl =
        mockMvc.put("/api/v1/groups/${group.id}/expenses/$id") {
            header("Authorization", caller.bearer)
            contentType = MediaType.APPLICATION_JSON
            content = body
        }

    private fun get(
        caller: TestUser,
        id: UUID,
    ): ResultActionsDsl = mockMvc.get("/api/v1/groups/${group.id}/expenses/$id") { header("Authorization", caller.bearer) }

    private fun removeReceipt(
        caller: TestUser,
        id: UUID,
    ): ResultActionsDsl = mockMvc.delete("/api/v1/groups/${group.id}/expenses/$id/receipt") { header("Authorization", caller.bearer) }

    private fun idOf(json: String): UUID = UUID.fromString(JsonPath.read(json, "$.id"))

    private fun payerRows(expenseId: UUID): List<Map<String, Any?>> =
        jdbcTemplate.queryForList("SELECT id, user_id, amount FROM expense_payers WHERE expense_id = ?", expenseId)

    private fun expenseCount(): Int =
        jdbcTemplate.queryForObject("SELECT COUNT(*) FROM expenses WHERE group_id = ?", Int::class.java, group.id)!!

    private fun notified(expenseId: UUID): List<UUID?> =
        jdbcTemplate.queryForList("SELECT user_id FROM notifications WHERE resource_id = ?", UUID::class.java, expenseId)

    private fun setStatus(
        member: TestUser,
        status: MemberStatus,
    ) {
        val membership = groupMemberRepository.findByGroupIdAndUserIdAndStatus(group.id, member.id, MemberStatus.ACTIVE)!!
        membership.status = status
        membership.leftAt = Instant.now()
        groupMemberRepository.save(membership)
    }

    private fun stubRate(
        from: String,
        rate: String,
    ) {
        whenever(exchangeRateService.getRateOn(eq(from), eq("USD"), any()))
            .thenReturn(ExchangeRateResponse(from, "USD", BigDecimal(rate), stale = false, date = today))
    }
}
