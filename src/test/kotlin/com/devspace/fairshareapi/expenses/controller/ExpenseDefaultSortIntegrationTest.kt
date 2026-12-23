package com.devspace.fairshareapi.expenses.controller

import com.devspace.fairshareapi.expenses.domain.Expense
import com.devspace.fairshareapi.expenses.domain.ExpensePayer
import com.devspace.fairshareapi.expenses.domain.ExpenseSplit
import com.devspace.fairshareapi.expenses.domain.SplitType
import com.devspace.fairshareapi.expenses.repository.ExpensePayerRepository
import com.devspace.fairshareapi.expenses.repository.ExpenseRepository
import com.devspace.fairshareapi.expenses.repository.ExpenseSplitRepository
import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import org.hamcrest.Matchers.contains
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.get
import org.springframework.transaction.support.TransactionTemplate
import java.math.BigDecimal
import java.time.LocalDate

class ExpenseDefaultSortIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var expenseRepository: ExpenseRepository

    @Autowired
    private lateinit var expensePayerRepository: ExpensePayerRepository

    @Autowired
    private lateinit var expenseSplitRepository: ExpenseSplitRepository

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    private lateinit var member: TestUser
    private lateinit var group: Group

    /** The backdated expense is added last, so creation order and date order differ. */
    @BeforeEach
    fun setUp() {
        member = createUser("member")
        group = createGroup(member)
        val today = LocalDate.now()
        saveExpense("today first", today, amount = 300)
        saveExpense("today second", today, amount = 100)
        saveExpense("backdated", today.minusDays(9), amount = 200)
    }

    @Test
    fun `expenses are listed by newest expense date, then newest created`() {
        assertOrder("", "today second", "today first", "backdated")
    }

    @Test
    fun `the default sort still applies when only paging is given`() {
        assertOrder("?page=0&size=2", "today second", "today first")
    }

    @Test
    fun `an explicit sort replaces the default`() {
        assertOrder("?sort=amount,asc", "today second", "backdated", "today first")
    }

    private fun assertOrder(
        query: String,
        vararg titles: String,
    ) {
        mockMvc
            .get("/api/v1/groups/${group.id}/expenses$query") {
                header("Authorization", member.bearer)
            }.andExpect {
                status { isOk() }
                jsonPath("$.content[*].title", contains(*titles))
            }
    }

    private fun saveExpense(
        title: String,
        date: LocalDate,
        amount: Long,
    ) {
        // The expense, who paid it and its share are saved together, as the database checks they add up
        transactionTemplate.executeWithoutResult {
            val expense =
                expenseRepository.save(
                    Expense(
                        group = group,
                        title = title,
                        amount = amount,
                        splitType = SplitType.EQUAL,
                        category = null,
                        expenseDate = date,
                        notes = null,
                        receiptKey = null,
                        createdBy = member.user,
                    ),
                )
            expensePayerRepository.save(ExpensePayer(expense = expense, user = member.user, amount = amount, originalAmount = amount))
            expenseSplitRepository.save(
                ExpenseSplit(expense = expense, user = member.user, amount = amount, targetCurrency = "USD", exchangeRate = BigDecimal.ONE),
            )
        }
    }
}
