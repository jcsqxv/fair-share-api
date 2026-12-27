package com.devspace.fairshareapi.expenses.controller

import com.devspace.fairshareapi.expenses.domain.SplitType
import com.devspace.fairshareapi.expenses.dto.ExpenseDetailDTO
import com.devspace.fairshareapi.expenses.dto.ExpenseSummaryDTO
import com.devspace.fairshareapi.expenses.service.ExpensePhotoService
import com.devspace.fairshareapi.expenses.service.ExpenseService
import com.devspace.fairshareapi.expenses.service.PayerProofService
import com.devspace.fairshareapi.expenses.service.ReceiptService
import com.devspace.fairshareapi.shared.exception.BusinessRuleException
import com.devspace.fairshareapi.shared.exception.GlobalExceptionHandler
import com.devspace.fairshareapi.shared.idempotency.IdempotentResult
import com.devspace.fairshareapi.users.dto.UserSummaryDTO
import com.devspace.fairshareapi.users.service.IdentitySyncService
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.eq
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.core.annotation.Order
import org.springframework.data.domain.PageImpl
import org.springframework.http.MediaType
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
import org.springframework.security.web.SecurityFilterChain
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

@WebMvcTest(controllers = [ExpenseController::class])
@AutoConfigureMockMvc(addFilters = false)
@Import(GlobalExceptionHandler::class, ExpenseControllerTest.TestSecurityConfig::class)
class ExpenseControllerTest {
    @Autowired
    lateinit var mockMvc: MockMvc

    @MockitoBean
    lateinit var expenseService: ExpenseService

    @MockitoBean
    lateinit var expensePhotoService: ExpensePhotoService

    @MockitoBean
    lateinit var receiptService: ReceiptService

    @MockitoBean
    lateinit var payerProofService: PayerProofService

    @MockitoBean
    lateinit var identitySyncService: IdentitySyncService

    @EnableWebSecurity
    class TestSecurityConfig {
        @Bean
        @Order(1)
        fun testSecurityFilterChain(http: HttpSecurity): SecurityFilterChain =
            http
                .securityMatcher("/api/v1/groups/**")
                .csrf { it.disable() }
                .authorizeHttpRequests { it.anyRequest().permitAll() }
                .build()
    }

    @Test
    fun `POST expenses returns 201 with expense detail`() {
        val groupId = UUID.randomUUID()
        whenever(expenseService.createExpense(any(), any(), anyOrNull()))
            .thenReturn(IdempotentResult(buildExpenseDetailDTO(groupId), replayed = false))

        val payerId = UUID.randomUUID()
        val splitUserId = UUID.randomUUID()
        val expenseDate = LocalDate.now().toString()

        val jsonRequest =
            """
            {
                "title": "Dinner",
                "amount": 100,
                "payers": [{"userId": "$payerId"}],
                "expenseDate": "$expenseDate",
                "splitType": "EQUAL",
                "splits": [
                    {
                        "userId": "$splitUserId"
                    }
                ]
            }
            """.trimIndent()

        mockMvc
            .post("/api/v1/groups/$groupId/expenses") {
                contentType = MediaType.APPLICATION_JSON
                content = jsonRequest
            }.andExpect {
                status { isCreated() }
                jsonPath("$.id") { exists() }
                jsonPath("$.title") { value("Dinner") }
                jsonPath("$.groupAmount") { value(100) }
                jsonPath("$.splitType") { value("EQUAL") }
                jsonPath("$.groupId") { value(groupId.toString()) }
            }
    }

    @Test
    fun `POST expenses returns 400 for validation failure`() {
        val groupId = UUID.randomUUID()

        // Missing title and negative amount
        val jsonRequest =
            """
            {
                "title": "",
                "amount": -10,
                "payers": [{"userId": "${UUID.randomUUID()}"}],
                "expenseDate": "${LocalDate.now()}",
                "splitType": "EQUAL",
                "splits": []
            }
            """.trimIndent()

        mockMvc
            .post("/api/v1/groups/$groupId/expenses") {
                contentType = MediaType.APPLICATION_JSON
                content = jsonRequest
            }.andExpect {
                status { isBadRequest() }
                jsonPath("$.error.code") { value("VALIDATION_ERROR") }
            }
    }

    @Test
    fun `POST expenses returns 400 for business rule violation`() {
        val groupId = UUID.randomUUID()
        whenever(expenseService.createExpense(any(), any(), anyOrNull())).thenThrow(BusinessRuleException("Invalid something"))

        val payerId = UUID.randomUUID()
        val splitUserId = UUID.randomUUID()

        val jsonRequest =
            """
            {
                "title": "Dinner",
                "amount": 100,
                "payers": [{"userId": "$payerId"}],
                "expenseDate": "${LocalDate.now()}",
                "splitType": "EQUAL",
                "splits": [
                    {
                        "userId": "$splitUserId"
                    }
                ]
            }
            """.trimIndent()

        mockMvc
            .post("/api/v1/groups/$groupId/expenses") {
                contentType = MediaType.APPLICATION_JSON
                content = jsonRequest
            }.andExpect {
                status { isBadRequest() }
                jsonPath("$.error.code") { value("BUSINESS_RULE_VIOLATION") }
            }
    }

    @Test
    fun `DELETE expense returns 204 and calls the service`() {
        val groupId = UUID.randomUUID()
        val expenseId = UUID.randomUUID()

        mockMvc
            .delete("/api/v1/groups/$groupId/expenses/$expenseId")
            .andExpect { status { isNoContent() } }

        verify(expenseService).deleteExpense(groupId, expenseId)
    }

    @Test
    fun `PUT expense returns 200 with the edited expense`() {
        val groupId = UUID.randomUUID()
        val expenseId = UUID.randomUUID()
        whenever(expenseService.updateExpense(eq(groupId), eq(expenseId), any())).thenReturn(buildExpenseDetailDTO(groupId))

        mockMvc
            .put("/api/v1/groups/$groupId/expenses/$expenseId") {
                contentType = MediaType.APPLICATION_JSON
                content =
                    """
                    {
                        "title": "Dinner",
                        "amount": 100,
                        "payers": [{"userId": "${UUID.randomUUID()}"}],
                        "expenseDate": "${LocalDate.now()}",
                        "splitType": "EQUAL",
                        "splits": [{ "userId": "${UUID.randomUUID()}" }]
                    }
                    """.trimIndent()
            }.andExpect {
                status { isOk() }
                jsonPath("$.groupAmount") { value(100) }
            }
    }

    @Test
    fun `PUT expense with an invalid body returns 400 without calling the service`() {
        mockMvc
            .put("/api/v1/groups/${UUID.randomUUID()}/expenses/${UUID.randomUUID()}") {
                contentType = MediaType.APPLICATION_JSON
                content =
                    """
                    {
                        "title": "",
                        "amount": -10,
                        "payers": [{"userId": "${UUID.randomUUID()}"}],
                        "expenseDate": "${LocalDate.now()}",
                        "splitType": "EQUAL",
                        "splits": []
                    }
                    """.trimIndent()
            }.andExpect { status { isBadRequest() } }

        verify(expenseService, never()).updateExpense(any(), any(), any())
    }

    @Test
    fun `GET expenses returns 200 with paginated expense summaries`() {
        val groupId = UUID.randomUUID()
        val summaryDTO = buildExpenseSummaryDTO(groupId)
        whenever(
            expenseService.getExpenses(
                groupId = eq(groupId),
                filter = any(),
                pageable = any(),
            ),
        ).thenReturn(PageImpl(listOf(summaryDTO)))

        mockMvc
            .get("/api/v1/groups/$groupId/expenses") {
                param("category", "Food")
                param("includeDeleted", "true")
            }.andExpect {
                status { isOk() }
                jsonPath("$.content[0].id") { value(summaryDTO.id.toString()) }
                jsonPath("$.content[0].title") { value("Dinner") }
                jsonPath("$.content[0].yourShare") { value(50) }
                jsonPath("$.content[0].deleted") { value(false) }
                jsonPath("$.totalElements") { value(1) }
            }
    }

    private fun buildExpenseDetailDTO(groupId: UUID) =
        ExpenseDetailDTO(
            id = UUID.randomUUID(),
            groupId = groupId,
            payers = emptyList(),
            title = "Dinner",
            originalAmount = 100L,
            originalCurrency = "USD",
            groupAmount = 100L,
            groupCurrency = "USD",
            exchangeRate = BigDecimal.ONE,
            rateDate = LocalDate.now(),
            splitType = SplitType.EQUAL,
            category = null,
            expenseDate = LocalDate.now(),
            notes = null,
            receiptUrl = null,
            createdBy = UserSummaryDTO(id = UUID.randomUUID(), displayName = "Ama", avatarUrl = null),
            createdAt = Instant.now(),
            updatedAt = Instant.now(),
            deleted = false,
            splits = emptyList(),
            photos = emptyList(),
        )

    private fun buildExpenseSummaryDTO(groupId: UUID) =
        ExpenseSummaryDTO(
            id = UUID.randomUUID(),
            groupId = groupId,
            payers = emptyList(),
            title = "Dinner",
            originalAmount = 100L,
            originalCurrency = "USD",
            groupAmount = 100L,
            groupCurrency = "USD",
            splitType = SplitType.EQUAL,
            category = "Food",
            expenseDate = LocalDate.now(),
            notes = null,
            receiptUrl = null,
            createdBy = UserSummaryDTO(id = UUID.randomUUID(), displayName = "Ama", avatarUrl = null),
            createdAt = Instant.now(),
            updatedAt = Instant.now(),
            deleted = false,
            yourGroupShare = 50L,
            yourShare = 50L,
            yourShareCurrency = "USD",
            recurringExpenseId = null,
        )
}
