package com.devspace.fairshareapi.expenses.controller

import com.devspace.fairshareapi.currencies.dto.ExchangeRateResponse
import com.devspace.fairshareapi.currencies.service.ExchangeRateService
import com.devspace.fairshareapi.expenses.balances.service.BalanceService
import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.groups.domain.GroupMember
import com.devspace.fairshareapi.groups.domain.GroupStatus
import com.devspace.fairshareapi.groups.domain.MemberRole
import com.devspace.fairshareapi.groups.domain.MemberStatus
import com.devspace.fairshareapi.notifications.shown
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import com.jayway.jsonpath.JsonPath
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.containsString
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.any
import org.mockito.kotlin.clearInvocations
import org.mockito.kotlin.eq
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.dao.DataIntegrityViolationException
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

class ExpenseEditIntegrationTest : ApiSecurityTestBase() {
    @MockitoBean
    private lateinit var exchangeRateService: ExchangeRateService

    @Autowired
    private lateinit var balanceService: BalanceService

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    // A USD group: Ama is the admin; Kofi and Yaw are members
    private lateinit var ama: TestUser
    private lateinit var kofi: TestUser
    private lateinit var yaw: TestUser
    private lateinit var outsider: TestUser
    private lateinit var group: Group

    private val today = LocalDate.now(ZoneOffset.UTC)

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        kofi = createUser("Kofi")
        yaw = createUser("Yaw")
        outsider = createUser("Outsider")
        group = createGroup(ama, kofi, yaw)
    }

    /** Repositories can't see soft-deleted expenses or settlements, and other tests' cleanup would fail on them. */
    @AfterEach
    fun removeRowsOtherTestsCannotClean() {
        jdbcTemplate.update("DELETE FROM settlements WHERE group_id = ?", group.id)
        jdbcTemplate.update("DELETE FROM expenses WHERE deleted_at IS NOT NULL")
    }

    @Test
    fun `the person who added it can change everything, and the old shares are replaced`() {
        val id = addExpense(kofi, body(payer = kofi, amount = 900, shares = listOf(kofi to null, yaw to null)))
        val oldSplitIds = splitIds(id)

        editExpense(
            kofi,
            id,
            body(title = "Lunch", payer = yaw, amount = 1000, splitType = "EXACT", shares = listOf(ama to 400, yaw to 600)),
        ).andExpect {
            status { isOk() }
            jsonPath("$.title") { value("Lunch") }
            jsonPath("$.payers[0].userId") { value(yaw.id.toString()) }
            jsonPath("$.groupAmount") { value(1000) }
            jsonPath("$.splitType") { value("EXACT") }
            jsonPath("$.splits[*].userId", contains(ama.id.toString(), yaw.id.toString()))
            jsonPath("$.splits[*].groupAmount", contains(400, 600))
        }

        val newSplitIds = splitIds(id)
        assertEquals(2, newSplitIds.size)
        assertTrue(newSplitIds.none { it in oldSplitIds })
    }

    @Test
    fun `an admin can edit an expense someone else added`() {
        val id = addExpense(kofi, body(payer = kofi, amount = 900))

        editExpense(ama, id, body(payer = kofi, amount = 1200)).andExpect {
            status { isOk() }
            jsonPath("$.groupAmount") { value(1200) }
        }
    }

    @Test
    fun `another member cannot edit it`() {
        val id = addExpense(kofi, body(payer = kofi, amount = 900))

        editExpense(yaw, id, body(payer = kofi, amount = 1200)).andExpect {
            status { isForbidden() }
            jsonPath("$.error.code") { value("ACCESS_DENIED") }
        }
        assertEquals(900L, groupAmount(id))
    }

    @Test
    fun `an outsider gets the same 403 whether or not the expense or group exists`() {
        val id = addExpense(kofi, body(payer = kofi, amount = 900))

        val responses =
            listOf(
                editExpense(outsider, id, body(payer = kofi, amount = 1200)),
                editExpense(outsider, UUID.randomUUID(), body(payer = kofi, amount = 1200)),
                editExpense(outsider, id, body(payer = kofi, amount = 1200), groupId = UUID.randomUUID()),
            ).map {
                it
                    .andExpect { status { isForbidden() } }
                    .andReturn()
                    .response.contentAsString
            }

        assertEquals(1, responses.distinct().size)
    }

    @Test
    fun `an expense that is missing, in another group or deleted gives 404`() {
        val otherGroup = createGroup(ama)
        val otherGroupExpense = addExpense(ama, body(payer = ama, amount = 500, shares = listOf(ama to null)), otherGroup.id)
        val deleted = addExpense(ama, body(payer = ama, amount = 900))
        mockMvc
            .delete("/api/v1/groups/${group.id}/expenses/$deleted") { header("Authorization", ama.bearer) }
            .andExpect { status { isNoContent() } }

        listOf(otherGroupExpense, UUID.randomUUID(), deleted).forEach { id ->
            editExpense(ama, id, body(payer = ama, amount = 1200)).andExpect {
                status { isNotFound() }
                jsonPath("$.error.code") { value("EXPENSE_NOT_FOUND") }
            }
        }
    }

    @Test
    fun `an expense in an archived group cannot be edited`() {
        val id = addExpense(ama, body(payer = ama, amount = 900))
        group.status = GroupStatus.ARCHIVED
        groupRepository.save(group)

        editExpense(ama, id, body(payer = ama, amount = 1200)).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("ARCHIVED_GROUP") }
        }
        assertEquals(900L, groupAmount(id))
    }

    @Test
    fun `an edit that leaves the money as it is keeps the shares and fetches no rate`() {
        stubRate("EUR", "1.1", rateDate = today)
        val id = addExpense(ama, body(payer = ama, amount = 900, currency = "EUR"))
        val oldSplitIds = splitIds(id)
        clearInvocations(exchangeRateService)

        editExpense(ama, id, body(title = "Team dinner", payer = ama, amount = 900, currency = "EUR", notes = "Paid by card"))
            .andExpect {
                status { isOk() }
                jsonPath("$.title") { value("Team dinner") }
                jsonPath("$.notes") { value("Paid by card") }
                jsonPath("$.groupAmount") { value(990) }
            }

        assertEquals(oldSplitIds, splitIds(id))
        verify(exchangeRateService, never()).getRateOn(any(), any(), any())
        verify(exchangeRateService, never()).getMinorUnitMultiplier(any(), any(), any())
    }

    @Test
    fun `changing the currency converts at the rate for the expense date`() {
        val id = addExpense(ama, body(payer = ama, amount = 900))
        stubRate("EUR", "1.1", rateDate = today)

        editExpense(ama, id, body(payer = ama, amount = 900, currency = "EUR")).andExpect {
            status { isOk() }
            jsonPath("$.originalAmount") { value(900) }
            jsonPath("$.originalCurrency") { value("EUR") }
            jsonPath("$.groupAmount") { value(990) }
            jsonPath("$.exchangeRate") { value(1.1) }
            jsonPath("$.splits[*].originalAmount", contains(300, 300, 300))
            jsonPath("$.splits[*].groupAmount", contains(330, 330, 330))
        }
    }

    @Test
    fun `changing the date converts again at the new date's rate`() {
        stubRate("EUR", "1.1", rateDate = today)
        val id = addExpense(ama, body(payer = ama, amount = 900, currency = "EUR"))
        val lastWeek = today.minusDays(7)
        stubRate("EUR", "1.2", rateDate = lastWeek, requested = lastWeek)

        editExpense(ama, id, body(payer = ama, amount = 900, currency = "EUR", expenseDate = lastWeek)).andExpect {
            status { isOk() }
            jsonPath("$.groupAmount") { value(1080) }
            jsonPath("$.rateDate") { value(lastWeek.toString()) }
        }
        verify(exchangeRateService).getMinorUnitMultiplier("USD", "USD", lastWeek)
    }

    @Test
    fun `correcting the amount keeps the stored rate and fetches no new one`() {
        stubRate("EUR", "1.1", rateDate = today)
        val id = addExpense(ama, body(payer = ama, amount = 900, currency = "EUR"))
        // The market moves, but the expense already has its rate
        stubRate("EUR", "1.5", rateDate = today)
        clearInvocations(exchangeRateService)

        editExpense(ama, id, body(payer = ama, amount = 1200, currency = "EUR")).andExpect {
            status { isOk() }
            jsonPath("$.groupAmount") { value(1320) }
            jsonPath("$.exchangeRate") { value(1.1) }
        }
        verify(exchangeRateService, never()).getRateOn(any(), any(), any())
    }

    @Test
    fun `balances are right after an edit that follows a confirmed settlement`() {
        val id = addExpense(ama, body(payer = ama, amount = 1000, shares = listOf(ama to null, kofi to null)))
        // Settlements can't be created through the API yet (#54), so insert one directly
        insertConfirmedSettlement(payer = kofi, recipient = ama, amount = 500L)
        assertEquals(0L, balanceService.getDerivedBalance(group.id, kofi.id))

        editExpense(ama, id, body(payer = ama, amount = 1600, shares = listOf(ama to null, kofi to null)))
            .andExpect { status { isOk() } }

        // Kofi now owes 800 for the expense and has paid 500
        assertEquals(-300L, balanceService.getDerivedBalance(group.id, kofi.id))
        assertEquals(300L, balanceService.getDerivedBalance(group.id, ama.id))
    }

    @Test
    fun `an edit is refused when a participant who has left would have their balance changed`() {
        val id = addExpense(ama, body(payer = ama, amount = 1500, splitType = "EXACT", shares = exact(500, 500, 500)))
        setStatus(kofi, MemberStatus.LEFT)

        editExpense(ama, id, body(payer = ama, amount = 1500, splitType = "EXACT", shares = exact(600, 400, 500)))
            .andExpect {
                status { isBadRequest() }
                jsonPath("$.error.code") { value("BUSINESS_RULE_VIOLATION") }
                jsonPath("$.error.message", containsString("Kofi"))
            }
        assertEquals(listOf(500L, 500L, 500L), shares(id))
    }

    @Test
    fun `a former member can stay on the expense when their balance does not change`() {
        val id = addExpense(ama, body(payer = ama, amount = 1500, splitType = "EXACT", shares = exact(500, 500, 500)))
        setStatus(kofi, MemberStatus.LEFT)

        editExpense(ama, id, body(payer = ama, amount = 1700, splitType = "EXACT", shares = exact(600, 500, 600)))
            .andExpect { status { isOk() } }
    }

    @Test
    fun `a former member cannot be added to an expense they were not on`() {
        val id = addExpense(ama, body(payer = ama, amount = 1000, shares = listOf(ama to null, kofi to null)))
        setStatus(yaw, MemberStatus.LEFT)

        editExpense(ama, id, body(payer = ama, amount = 900)).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.message", containsString("not an active member"))
        }
    }

    @Test
    fun `the title of an expense with a former member can still be fixed`() {
        val id = addExpense(kofi, body(payer = kofi, amount = 900))
        setStatus(kofi, MemberStatus.LEFT)

        editExpense(ama, id, body(title = "Dinner at Bukka", payer = kofi, amount = 900)).andExpect {
            status { isOk() }
            jsonPath("$.title") { value("Dinner at Bukka") }
        }
    }

    @Test
    fun `active people on the old or new expense are notified, except the person who edited it`() {
        // Ama (admin) edits; Kofi paid; Yaw is taken off; Efua is put on
        val efua = createUser("Efua")
        val bigGroup = createGroup(ama, kofi, yaw, efua)
        val id =
            addExpense(kofi, body(payer = kofi, amount = 1000, shares = listOf(kofi to null, yaw to null)), bigGroup.id)

        editExpense(ama, id, body(payer = kofi, amount = 1000, shares = listOf(kofi to null, efua to null)), bigGroup.id)
            .andExpect { status { isOk() } }

        val recipients =
            jdbcTemplate
                .queryForList(
                    "SELECT user_id FROM notifications WHERE type = 'EXPENSE_EDITED' AND resource_id = ?",
                    UUID::class.java,
                    id,
                ).toSet()
        assertEquals(setOf(kofi.id, yaw.id, efua.id), recipients)
        assertEquals(
            listOf("Ama edited Dinner|Now USD 10.00"),
            jdbcTemplate
                .queryForList(
                    "SELECT DISTINCT ${shown(
                        "title",
                    )} || '|' || ${shown("body")} FROM notifications WHERE type = 'EXPENSE_EDITED' AND resource_id = ?",
                    String::class.java,
                    id,
                ),
        )
    }

    @Test
    fun `an edit writes one audit entry with the expense before and after`() {
        val id = addExpense(kofi, body(payer = kofi, amount = 900))

        editExpense(ama, id, body(payer = kofi, amount = 1200, shares = listOf(kofi to null, yaw to null)))
            .andExpect { status { isOk() } }

        val rows =
            jdbcTemplate.queryForList(
                """
                SELECT actor_id, before ->> 'groupAmount' AS before_amount, after ->> 'groupAmount' AS after_amount,
                       jsonb_array_length(before -> 'splits') AS before_splits, jsonb_array_length(after -> 'splits') AS after_splits
                FROM audit_logs WHERE action = 'EXPENSE_UPDATED' AND resource_id = ?
                """.trimIndent(),
                id,
            )
        assertEquals(1, rows.size)
        assertEquals(ama.id, rows[0]["actor_id"])
        assertEquals("900", rows[0]["before_amount"])
        assertEquals("1200", rows[0]["after_amount"])
        assertEquals(3, rows[0]["before_splits"])
        assertEquals(2, rows[0]["after_splits"])
    }

    @Test
    fun `viewing after an edit shows the new expense`() {
        val id = addExpense(kofi, body(payer = kofi, amount = 900))
        editExpense(kofi, id, body(payer = kofi, amount = 600, shares = listOf(kofi to null, yaw to null)))

        mockMvc
            .get("/api/v1/groups/${group.id}/expenses/$id") { header("Authorization", yaw.bearer) }
            .andExpect {
                jsonPath("$.groupAmount") { value(600) }
                jsonPath("$.splits.length()") { value(2) }
            }
        mockMvc
            .get("/api/v1/groups/${group.id}/expenses") { header("Authorization", yaw.bearer) }
            .andExpect { jsonPath("$.content[0].yourShare") { value(300) } }
    }

    // R14 limits: refused with 400, never a 500, on both create and edit

    @Test
    fun `a participant listed twice is refused`() {
        val id = addExpense(ama, body(payer = ama, amount = 900))
        val twice = body(payer = ama, amount = 900, shares = listOf(ama to null, kofi to null, kofi to null))

        addExpenseRaw(ama, twice).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.message", containsString("more than once"))
        }
        editExpense(ama, id, twice).andExpect { status { isBadRequest() } }
    }

    @Test
    fun `an amount or share over 10^12 minor units is refused`() {
        val id = addExpense(ama, body(payer = ama, amount = 900))
        val tooLarge = 1_000_000_000_001L
        val bodies =
            listOf(
                body(payer = ama, amount = tooLarge),
                body(payer = ama, amount = tooLarge + 1, splitType = "EXACT", shares = listOf(ama to tooLarge, kofi to 1)),
                // Shares that overflow a Long when added up
                body(
                    payer = ama,
                    amount = 2,
                    splitType = "EXACT",
                    shares = listOf(ama to Long.MAX_VALUE, kofi to Long.MAX_VALUE, yaw to 4),
                ),
            )

        bodies.forEach {
            addExpenseRaw(ama, it).andExpect {
                status { isBadRequest() }
                jsonPath("$.error.code") { value("VALIDATION_ERROR") }
            }
            editExpense(ama, id, it).andExpect { status { isBadRequest() } }
        }
    }

    @Test
    fun `an amount over 10^12 minor units once converted is refused`() {
        stubRate("USD", "16400", rateDate = today, to = "IDR")
        val idrGroup = groupRepository.save(Group(name = "Bali", currency = "IDR", createdBy = ama.user))
        groupMemberRepository.save(
            GroupMember(
                group = idrGroup,
                user = ama.user,
                role = MemberRole.ADMIN,
                status = MemberStatus.ACTIVE,
            ),
        )
        // USD 100 million is IDR 1.64 trillion, past the limit in rupiah
        val request = body(payer = ama, amount = 10_000_000_000L, currency = "USD", shares = listOf(ama to null))

        addExpenseRaw(ama, request, idrGroup.id).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("BUSINESS_RULE_VIOLATION") }
        }
    }

    @Test
    fun `notes over 1000 characters are refused`() {
        val id = addExpense(ama, body(payer = ama, amount = 900))
        val request = body(payer = ama, amount = 900, notes = "x".repeat(1001))

        addExpenseRaw(ama, request).andExpect { status { isBadRequest() } }
        editExpense(ama, id, request).andExpect { status { isBadRequest() } }
        addExpenseRaw(ama, body(payer = ama, amount = 900, notes = "x".repeat(1000))).andExpect { status { isCreated() } }
    }

    @Test
    fun `an expense dated more than 5 years ago is refused`() {
        val id = addExpense(ama, body(payer = ama, amount = 900))
        val request = body(payer = ama, amount = 900, expenseDate = today.minusYears(5).minusDays(1))

        addExpenseRaw(ama, request).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("BUSINESS_RULE_VIOLATION") }
        }
        editExpense(ama, id, request).andExpect { status { isBadRequest() } }
        addExpenseRaw(ama, body(payer = ama, amount = 900, expenseDate = today.minusYears(5))).andExpect {
            status { isCreated() }
        }
    }

    @Test
    fun `the database refuses two live shares for one person on one expense`() {
        val id = addExpense(ama, body(payer = ama, amount = 900))

        val error =
            assertThrows<DataIntegrityViolationException> {
                jdbcTemplate.update(
                    """
                    INSERT INTO expense_splits (id, expense_id, user_id, amount, target_currency, exchange_rate, original_amount)
                    VALUES (?, ?, ?, 1, 'USD', 1, 1)
                    """.trimIndent(),
                    UUID.randomUUID(),
                    id,
                    ama.id,
                )
            }
        assertTrue(error.message!!.contains("uq_expense_splits_expense_user"))
    }

    private fun exact(
        amaShare: Long,
        kofiShare: Long,
        yawShare: Long,
    ) = listOf(ama to amaShare, kofi to kofiShare, yaw to yawShare)

    private fun body(
        payer: TestUser,
        amount: Long,
        title: String = "Dinner",
        currency: String? = null,
        expenseDate: LocalDate = today,
        splitType: String = "EQUAL",
        notes: String? = null,
        shares: List<Pair<TestUser, Long?>> = listOf(ama to null, kofi to null, yaw to null),
    ): String {
        val currencyField = currency?.let { "\"currency\": \"$it\"," } ?: ""
        val notesField = notes?.let { "\"notes\": \"$it\"," } ?: ""
        val splits =
            shares.joinToString(",") { (user, share) ->
                if (share == null) """{"userId":"${user.id}"}""" else """{"userId":"${user.id}","amount":$share}"""
            }
        return """
            {
              "title": "$title",
              "amount": $amount,
              $currencyField
              $notesField
              "payers": [{"userId": "${payer.id}"}],
              "expenseDate": "$expenseDate",
              "splitType": "$splitType",
              "splits": [$splits]
            }
            """.trimIndent()
    }

    private fun addExpenseRaw(
        caller: TestUser,
        body: String,
        groupId: UUID = group.id,
    ): ResultActionsDsl =
        mockMvc.post("/api/v1/groups/$groupId/expenses") {
            header("Authorization", caller.bearer)
            contentType = MediaType.APPLICATION_JSON
            content = body
        }

    private fun addExpense(
        caller: TestUser,
        body: String,
        groupId: UUID = group.id,
    ): UUID {
        val response =
            addExpenseRaw(caller, body, groupId)
                .andExpect { status { isCreated() } }
                .andReturn()
                .response.contentAsString
        return UUID.fromString(JsonPath.read(response, "$.id"))
    }

    private fun editExpense(
        caller: TestUser,
        expenseId: UUID,
        body: String,
        groupId: UUID = group.id,
    ): ResultActionsDsl =
        mockMvc.put("/api/v1/groups/$groupId/expenses/$expenseId") {
            header("Authorization", caller.bearer)
            contentType = MediaType.APPLICATION_JSON
            content = body
        }

    private fun stubRate(
        from: String,
        rate: String,
        rateDate: LocalDate,
        requested: LocalDate? = null,
        to: String = "USD",
    ) {
        val response = ExchangeRateResponse(from, to, BigDecimal(rate), stale = false, date = rateDate)
        if (requested == null) {
            whenever(exchangeRateService.getRateOn(eq(from), eq(to), any())).thenReturn(response)
        } else {
            whenever(exchangeRateService.getRateOn(from, to, requested)).thenReturn(response)
        }
    }

    private fun splitIds(expenseId: UUID): Set<UUID> =
        jdbcTemplate
            .queryForList("SELECT id FROM expense_splits WHERE expense_id = ?", UUID::class.java, expenseId)
            .filterNotNull()
            .toSet()

    private fun shares(expenseId: UUID): List<Long> =
        jdbcTemplate
            .queryForList(
                """
                SELECT s.amount FROM expense_splits s JOIN users u ON u.id = s.user_id
                WHERE s.expense_id = ? ORDER BY u.display_name
                """.trimIndent(),
                Long::class.java,
                expenseId,
            ).filterNotNull()

    private fun groupAmount(expenseId: UUID): Long =
        jdbcTemplate.queryForObject("SELECT amount FROM expenses WHERE id = ?", Long::class.java, expenseId)!!

    private fun setStatus(
        member: TestUser,
        status: MemberStatus,
    ) {
        val membership = groupMemberRepository.findByGroupIdAndUserIdAndStatus(group.id, member.id, MemberStatus.ACTIVE)!!
        membership.status = status
        membership.leftAt = Instant.now()
        groupMemberRepository.save(membership)
    }

    private fun insertConfirmedSettlement(
        payer: TestUser,
        recipient: TestUser,
        amount: Long,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO settlements (id, group_id, payer_id, recipient_id, amount, status, proof_type, proof_reference, resolved_at)
            VALUES (?, ?, ?, ?, ?, 'CONFIRMED', 'TRANSACTION_REFERENCE', 'test', now())
            """.trimIndent(),
            UUID.randomUUID(),
            group.id,
            payer.id,
            recipient.id,
            amount,
        )
    }
}
