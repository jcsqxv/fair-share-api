package com.devspace.fairshareapi.expenses.controller

import com.devspace.fairshareapi.currencies.dto.ExchangeRateResponse
import com.devspace.fairshareapi.currencies.service.ExchangeRateService
import com.devspace.fairshareapi.expenses.balances.service.BalanceService
import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.shared.exception.ServiceUnavailableException
import com.devspace.fairshareapi.shared.exception.UnsupportedCurrencyException
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import org.hamcrest.Matchers.contains
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.eq
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import java.math.BigDecimal
import java.time.LocalDate
import java.time.ZoneOffset

class ExpenseCurrencyIntegrationTest : ApiSecurityTestBase() {
    @MockitoBean
    private lateinit var exchangeRateService: ExchangeRateService

    @Autowired
    private lateinit var balanceService: BalanceService

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    // A USD group; Kofi sees his shares in EUR
    private lateinit var ama: TestUser
    private lateinit var kofi: TestUser
    private lateinit var yaw: TestUser
    private lateinit var group: Group

    private val today = LocalDate.now(ZoneOffset.UTC)

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        kofi = createUser("Kofi")
        yaw = createUser("Yaw")
        kofi.user.defaultCurrency = "EUR"
        userRepository.save(kofi.user)
        group = createGroup(ama, kofi, yaw)

        whenever(exchangeRateService.getMinorUnitMultiplier(eq("USD"), eq("EUR"), any())).thenReturn(BigDecimal("0.9"))
    }

    @Test
    fun `an expense in the group's currency is stored as before, at a rate of 1`() {
        addExpense(amount = 900, currency = null).andExpect {
            status { isCreated() }
            jsonPath("$.originalAmount") { value(900) }
            jsonPath("$.originalCurrency") { value("USD") }
            jsonPath("$.groupAmount") { value(900) }
            jsonPath("$.groupCurrency") { value("USD") }
            jsonPath("$.exchangeRate") { value(1) }
            jsonPath("$.rateDate") { value(today.toString()) }
            jsonPath("$.splits[*].originalAmount", contains(300, 300, 300))
            jsonPath("$.splits[*].groupAmount", contains(300, 300, 300))
        }
        verify(exchangeRateService, never()).getRateOn(any(), any(), any())
    }

    @Test
    fun `naming the group's own currency is the same as leaving it out`() {
        addExpense(amount = 900, currency = "usd").andExpect {
            status { isCreated() }
            jsonPath("$.originalCurrency") { value("USD") }
            jsonPath("$.exchangeRate") { value(1) }
        }
        verify(exchangeRateService, never()).getRateOn(any(), any(), any())
    }

    @Test
    fun `an expense in euros is converted once, and balances use the converted amounts`() {
        stubRate("EUR", "1.1", rateDate = today)

        addExpense(amount = 10000, currency = "eur").andExpect {
            status { isCreated() }
            jsonPath("$.originalAmount") { value(10000) }
            jsonPath("$.originalCurrency") { value("EUR") }
            jsonPath("$.groupAmount") { value(11000) }
            jsonPath("$.groupCurrency") { value("USD") }
            jsonPath("$.exchangeRate") { value(1.1) }
            jsonPath("$.splits[*].originalAmount", contains(3334, 3333, 3333))
            jsonPath("$.splits[*].groupAmount", contains(3668, 3666, 3666))
        }

        // Ama paid 110.00 and owes 36.68; Kofi owes 36.66
        assertEquals(7332L, balanceService.getDerivedBalance(group.id, ama.id))
        assertEquals(-3666L, balanceService.getDerivedBalance(group.id, kofi.id))
        mockMvc.get("/api/v1/groups/${group.id}/balances/totals") { header("Authorization", ama.bearer) }.andExpect {
            status { isOk() }
            jsonPath("$.currency") { value("USD") }
            jsonPath("$.members[*].paid", contains(11000, 0, 0))
            jsonPath("$.members[*].share", contains(3668, 3666, 3666))
            jsonPath("$.members[*].balance", contains(7332, -3666, -3666))
        }
    }

    @Test
    fun `exact shares in euros are converted and still add up`() {
        stubRate("EUR", "1.1", rateDate = today)

        addExpense(
            amount = 1000,
            currency = "EUR",
            splitType = "EXACT",
            shares = listOf(ama to 333, kofi to 667),
        ).andExpect {
            status { isCreated() }
            jsonPath("$.groupAmount") { value(1100) }
            // 366.3 and 733.7: the larger fraction gets the missing unit
            jsonPath("$.splits[*].groupAmount", contains(366, 734))
        }
    }

    @Test
    fun `each person's own currency uses the expense date's rate`() {
        val date = today.minusDays(10)
        stubRate("EUR", "1.1", rateDate = date, requested = date)

        addExpense(amount = 10000, currency = "EUR", expenseDate = date).andExpect { status { isCreated() } }

        verify(exchangeRateService).getMinorUnitMultiplier("USD", "EUR", date)
    }

    @Test
    fun `a back-dated expense uses that date's rate and reports the date the provider used`() {
        // A Sunday expense: the provider answers with Friday's rate
        val date = today.minusDays(10)
        stubRate("EUR", "1.1", rateDate = date.minusDays(2), requested = date)

        addExpense(amount = 10000, currency = "EUR", expenseDate = date).andExpect {
            status { isCreated() }
            jsonPath("$.rateDate") { value(date.minusDays(2).toString()) }
        }
    }

    @Test
    fun `an expense dated tomorrow uses today's rate, because there is none for the future`() {
        stubRate("EUR", "1.1", rateDate = today, requested = today)

        addExpense(amount = 10000, currency = "EUR", expenseDate = today.plusDays(1)).andExpect {
            status { isCreated() }
        }
        verify(exchangeRateService).getRateOn("EUR", "USD", today)
    }

    @Test
    fun `an unsupported currency is refused and nothing is saved`() {
        doThrow(UnsupportedCurrencyException("XYZ")).whenever(exchangeRateService).validateCurrencyCode("XYZ")

        addExpense(amount = 1000, currency = "XYZ").andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("UNSUPPORTED_CURRENCY") }
        }
        assertEquals(0, expenseCount())
    }

    @Test
    fun `a rate provider failure returns 503 and nothing is saved`() {
        whenever(exchangeRateService.getRateOn(eq("EUR"), eq("USD"), any()))
            .thenThrow(ServiceUnavailableException(message = "Provider service not available"))

        addExpense(amount = 1000, currency = "EUR").andExpect { status { isServiceUnavailable() } }

        assertEquals(0, expenseCount())
    }

    @Test
    fun `an amount too small to convert is refused`() {
        stubRate("JPY", "0.004", rateDate = today)

        addExpense(amount = 1, currency = "JPY", shares = listOf(ama to null)).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("BUSINESS_RULE_VIOLATION") }
        }
        assertEquals(0, expenseCount())
    }

    @Test
    fun `viewing and listing show the original and converted amounts`() {
        stubRate("EUR", "1.1", rateDate = today)
        val id =
            com.jayway.jsonpath.JsonPath.read<String>(
                addExpense(amount = 10000, currency = "EUR")
                    .andReturn()
                    .response.contentAsString,
                "$.id",
            )

        mockMvc
            .get("/api/v1/groups/${group.id}/expenses/$id") { header("Authorization", kofi.bearer) }
            .andExpect {
                jsonPath("$.originalAmount") { value(10000) }
                jsonPath("$.originalCurrency") { value("EUR") }
                jsonPath("$.groupAmount") { value(11000) }
                jsonPath("$.splits[1].originalAmount") { value(3333) }
                // Kofi's 36.66 in his own currency at 0.9
                jsonPath("$.splits[1].targetAmount") { value(3299) }
            }
        mockMvc
            .get("/api/v1/groups/${group.id}/expenses?sort=groupAmount,desc") { header("Authorization", kofi.bearer) }
            .andExpect {
                status { isOk() }
                jsonPath("$.content[0].originalAmount") { value(10000) }
                jsonPath("$.content[0].originalCurrency") { value("EUR") }
                jsonPath("$.content[0].groupAmount") { value(11000) }
                jsonPath("$.content[0].groupCurrency") { value("USD") }
            }
    }

    private fun stubRate(
        from: String,
        rate: String,
        rateDate: LocalDate,
        requested: LocalDate? = null,
    ) {
        val response =
            ExchangeRateResponse(
                baseCurrency = from,
                targetCurrency = "USD",
                rate = BigDecimal(rate),
                stale = false,
                date = rateDate,
            )
        if (requested == null) {
            whenever(exchangeRateService.getRateOn(eq(from), eq("USD"), any())).thenReturn(response)
        } else {
            whenever(exchangeRateService.getRateOn(from, "USD", requested)).thenReturn(response)
        }
    }

    private fun expenseCount(): Int =
        jdbcTemplate.queryForObject("SELECT COUNT(*) FROM expenses WHERE group_id = ?", Int::class.java, group.id)!!

    private fun addExpense(
        amount: Long,
        currency: String?,
        expenseDate: LocalDate = today,
        splitType: String = "EQUAL",
        shares: List<Pair<TestUser, Long?>> = listOf(ama to null, kofi to null, yaw to null),
    ): ResultActionsDsl {
        val currencyField = currency?.let { "\"currency\": \"$it\"," } ?: ""
        val splits =
            shares.joinToString(",") { (user, share) ->
                if (share == null) """{"userId":"${user.id}"}""" else """{"userId":"${user.id}","amount":$share}"""
            }
        return mockMvc.post("/api/v1/groups/${group.id}/expenses") {
            header("Authorization", ama.bearer)
            contentType = MediaType.APPLICATION_JSON
            content =
                """
                {
                  "title": "Dinner",
                  "amount": $amount,
                  $currencyField
                  "payers": [{"userId": "${ama.id}"}],
                  "expenseDate": "$expenseDate",
                  "splitType": "$splitType",
                  "splits": [$splits]
                }
                """.trimIndent()
        }
    }
}
