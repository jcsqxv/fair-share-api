package com.devspace.fairshareapi.expenses.controller

import com.devspace.fairshareapi.expenses.domain.Expense
import com.devspace.fairshareapi.expenses.domain.ExpensePayer
import com.devspace.fairshareapi.expenses.domain.ExpenseSplit
import com.devspace.fairshareapi.expenses.domain.SplitType
import com.devspace.fairshareapi.expenses.repository.ExpensePayerRepository
import com.devspace.fairshareapi.expenses.repository.ExpenseRepository
import com.devspace.fairshareapi.expenses.repository.ExpenseSplitRepository
import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.groups.domain.MemberStatus
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import jakarta.persistence.EntityManagerFactory
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.hasEntry
import org.hamcrest.Matchers.nullValue
import org.hibernate.SessionFactory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.transaction.support.TransactionTemplate
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/** What the expense list says about each expense: the caller's share, who added it and where it came from. */
class ExpenseListResponseIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var expenseRepository: ExpenseRepository

    @Autowired
    private lateinit var expenseSplitRepository: ExpenseSplitRepository

    @Autowired
    private lateinit var expensePayerRepository: ExpensePayerRepository

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    @Autowired
    private lateinit var entityManagerFactory: EntityManagerFactory

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    private lateinit var ama: TestUser
    private lateinit var kofi: TestUser
    private lateinit var group: Group

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        kofi = createUser("Kofi")
        group = createGroup(ama, kofi)
    }

    @Test
    fun `the caller's share is sent in the group's currency and in their own`() {
        jdbcTemplate.update("UPDATE groups SET currency = 'EUR' WHERE id = ?", group.id)
        saveExpense(group, createdBy = ama, ama to 501L, kofi to 500L)

        listExpenses(ama, group).andExpect {
            status { isOk() }
            jsonPath("$.content[0].groupCurrency") { value("EUR") }
            jsonPath("$.content[0].yourGroupShare") { value(501) }
            // 501 * 12.5 = 6262.5, rounded down
            jsonPath("$.content[0].yourShare") { value(6262) }
            jsonPath("$.content[0].yourShareCurrency") { value("GHS") }
        }
    }

    @Test
    fun `someone who isn't part of an expense has no share and no share currency`() {
        saveExpense(group, createdBy = ama, ama to 500L)

        listExpenses(kofi, group).andExpect {
            status { isOk() }
            jsonPath("$.content[0].yourGroupShare") { value(0) }
            jsonPath("$.content[0].yourShare") { value(0) }
            jsonPath("$.content[0]", hasEntry(equalTo("yourShareCurrency"), nullValue()))
        }
    }

    @Test
    fun `an expense entered by hand has no recurring expense`() {
        saveExpense(group, createdBy = ama, ama to 500L)

        listExpenses(ama, group).andExpect {
            jsonPath("$.content[0]", hasEntry(equalTo("recurringExpenseId"), nullValue()))
        }
    }

    @Test
    fun `the person who added an expense is named, also after they leave`() {
        saveExpense(group, createdBy = kofi, ama to 500L)
        val membership = groupMemberRepository.findByGroupIdAndUserIdAndStatus(group.id, kofi.id, MemberStatus.ACTIVE)!!
        membership.status = MemberStatus.LEFT
        membership.leftAt = Instant.now()
        groupMemberRepository.save(membership)

        listExpenses(ama, group).andExpect {
            status { isOk() }
            jsonPath("$.content[0].createdBy.id") { value(kofi.id.toString()) }
            jsonPath("$.content[0].createdBy.displayName") { value("Kofi") }
        }
    }

    @Test
    fun `the number of queries does not grow with the number of people who added expenses`() {
        val others = (1..4).map { createUser("Member$it") }
        val oneCreator = createGroup(ama, *others.toTypedArray())
        val manyCreators = createGroup(ama, *others.toTypedArray())
        // Ama pays them all: payers are loaded with the page, so a creator who paid would hide an extra query
        others.forEach {
            saveExpense(oneCreator, createdBy = others.first(), ama to 500L)
            saveExpense(manyCreators, createdBy = it, ama to 500L)
        }

        // A user's first request also updates their profile, so get that out of the way
        listExpenses(ama, group).andExpect { status { isOk() } }

        assertEquals(queriesToList(oneCreator), queriesToList(manyCreators))
    }

    private fun queriesToList(group: Group): Long {
        val statistics = entityManagerFactory.unwrap(SessionFactory::class.java).statistics
        statistics.isStatisticsEnabled = true
        statistics.clear()
        try {
            listExpenses(ama, group).andExpect {
                status { isOk() }
                jsonPath("$.content.length()") { value(4) }
            }
            return statistics.prepareStatementCount
        } finally {
            statistics.isStatisticsEnabled = false
        }
    }

    private fun listExpenses(
        user: TestUser,
        group: Group,
    ): ResultActionsDsl = mockMvc.get("/api/v1/groups/${group.id}/expenses") { header("Authorization", user.bearer) }

    /** An expense Ama paid. Each person's own currency is GHS, at 12.5 to one of the group's. */
    private fun saveExpense(
        group: Group,
        createdBy: TestUser,
        vararg shares: Pair<TestUser, Long>,
    ) {
        // The expense, who paid it and its shares are saved together, as the database checks they add up
        transactionTemplate.executeWithoutResult {
            val expense =
                expenseRepository.save(
                    Expense(
                        group = group,
                        title = "Dinner",
                        amount = shares.sumOf { it.second },
                        splitType = SplitType.EXACT,
                        category = null,
                        expenseDate = LocalDate.now(),
                        notes = null,
                        createdBy = createdBy.user,
                    ),
                )
            expenseSplitRepository.saveAll(
                shares.map { (user, amount) ->
                    ExpenseSplit(
                        expense = expense,
                        user = user.user,
                        amount = amount,
                        targetCurrency = "GHS",
                        exchangeRate = BigDecimal("12.5"),
                    )
                },
            )
            expensePayerRepository.save(
                ExpensePayer(expense = expense, user = ama.user, amount = expense.amount, originalAmount = expense.amount),
            )
        }
    }
}
