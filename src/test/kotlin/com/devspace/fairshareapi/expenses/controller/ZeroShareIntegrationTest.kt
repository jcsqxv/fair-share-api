package com.devspace.fairshareapi.expenses.controller

import com.devspace.fairshareapi.expenses.repository.ExpenseRepository
import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.post
import java.time.LocalDate

class ZeroShareIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var expenseRepository: ExpenseRepository

    private lateinit var payer: TestUser
    private lateinit var member: TestUser
    private lateinit var group: Group

    @BeforeEach
    fun setUp() {
        payer = createUser("payer")
        member = createUser("member")
        group = createGroup(payer, member)
    }

    @Test
    fun `an equal split too small to give everyone a share is rejected`() {
        createExpense(amount = 1, splitType = "EQUAL", payerShare = null, memberShare = null).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("BUSINESS_RULE_VIOLATION") }
        }

        assertEquals(0, savedExpenses())
    }

    @Test
    fun `an exact split with a zero share is rejected`() {
        createExpense(amount = 10, splitType = "EXACT", payerShare = 10, memberShare = 0).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("VALIDATION_ERROR") }
        }

        assertEquals(0, savedExpenses())
    }

    @Test
    fun `the smallest equal split that gives everyone a share is accepted`() {
        createExpense(amount = 2, splitType = "EQUAL", payerShare = null, memberShare = null).andExpect {
            status { isCreated() }
            jsonPath("$.splits[0].groupAmount") { value(1) }
            jsonPath("$.splits[1].groupAmount") { value(1) }
        }

        assertEquals(1, savedExpenses())
    }

    private fun createExpense(
        amount: Long,
        splitType: String,
        payerShare: Long?,
        memberShare: Long?,
    ): ResultActionsDsl =
        mockMvc.post("/api/v1/groups/${group.id}/expenses") {
            header("Authorization", payer.bearer)
            contentType = MediaType.APPLICATION_JSON
            content =
                """
                {
                  "title": "Snack",
                  "amount": $amount,
                  "payers": [{"userId": "${payer.id}"}],
                  "expenseDate": "${LocalDate.now()}",
                  "splitType": "$splitType",
                  "splits": [
                    {"userId": "${payer.id}", "amount": $payerShare},
                    {"userId": "${member.id}", "amount": $memberShare}
                  ]
                }
                """.trimIndent()
        }

    private fun savedExpenses(): Int = expenseRepository.findAllByGroupIdIncludingDeleted(group.id).size
}
