package com.devspace.fairshareapi.expenses.controller

import com.devspace.fairshareapi.expenses.domain.Expense
import com.devspace.fairshareapi.expenses.domain.ExpensePayer
import com.devspace.fairshareapi.expenses.domain.ExpenseSplit
import com.devspace.fairshareapi.expenses.domain.SplitType
import com.devspace.fairshareapi.expenses.repository.ExpensePayerRepository
import com.devspace.fairshareapi.expenses.repository.ExpenseRepository
import com.devspace.fairshareapi.expenses.repository.ExpenseSplitRepository
import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.groups.domain.GroupStatus
import com.devspace.fairshareapi.groups.domain.MemberStatus
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import jakarta.persistence.EntityManagerFactory
import org.hamcrest.Matchers.contains
import org.hibernate.SessionFactory
import org.junit.jupiter.api.AfterEach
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
import java.util.UUID

class ExpenseDetailIntegrationTest : ApiSecurityTestBase() {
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
    private lateinit var outsider: TestUser
    private lateinit var group: Group

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        kofi = createUser("Kofi")
        outsider = createUser("Outsider")
        group = createGroup(ama, kofi)
    }

    /** Repositories can't see soft-deleted expenses, and other tests' cleanup would fail on them. */
    @AfterEach
    fun removeDeletedExpenses() {
        jdbcTemplate.update("DELETE FROM expenses WHERE deleted_at IS NOT NULL")
    }

    @Test
    fun `a member sees the expense with everyone's name and share`() {
        val expense = saveExpense(group, ama to 501L, kofi to 500L)

        getExpense(kofi, expense.id).andExpect {
            status { isOk() }
            jsonPath("$.id") { value(expense.id.toString()) }
            jsonPath("$.payers[0].userId") { value(ama.id.toString()) }
            jsonPath("$.groupAmount") { value(1001) }
            jsonPath("$.deleted") { value(false) }
            jsonPath("$.splits[*].displayName", contains("Ama", "Kofi"))
            jsonPath("$.splits[*].groupAmount", contains(501, 500))
            jsonPath("$.splits[0].targetCurrency") { value("EUR") }
            jsonPath("$.splits[0].exchangeRate") { value(0.9) }
            // 501 * 0.9 = 450.9, rounded down as in the expense list
            jsonPath("$.splits[*].targetAmount", contains(450, 450))
        }
    }

    @Test
    fun `the share in the member's currency matches the expense list`() {
        val expense = saveExpense(group, ama to 501L, kofi to 500L)

        getExpense(ama, expense.id).andExpect { jsonPath("$.splits[0].targetAmount") { value(450) } }
        mockMvc
            .get("/api/v1/groups/${group.id}/expenses") { header("Authorization", ama.bearer) }
            .andExpect { jsonPath("$.content[0].yourShare") { value(450) } }
    }

    @Test
    fun `a deleted expense is returned and marked as deleted`() {
        val expense = saveExpense(group, ama to 500L, kofi to 500L)
        expense.deletedAt = Instant.now()
        expenseRepository.save(expense)

        getExpense(ama, expense.id).andExpect {
            status { isOk() }
            jsonPath("$.deleted") { value(true) }
            jsonPath("$.splits.length()") { value(2) }
        }
    }

    @Test
    fun `someone who has left still appears in the shares`() {
        val expense = saveExpense(group, ama to 500L, kofi to 500L)
        val membership =
            groupMemberRepository.findByGroupIdAndUserIdAndStatus(group.id, kofi.id, MemberStatus.ACTIVE)!!
        membership.status = MemberStatus.LEFT
        membership.leftAt = Instant.now()
        groupMemberRepository.save(membership)

        getExpense(ama, expense.id).andExpect {
            status { isOk() }
            jsonPath("$.splits[*].displayName", contains("Ama", "Kofi"))
        }
        getExpense(kofi, expense.id).andExpect { status { isForbidden() } }
    }

    @Test
    fun `the person who added the expense is named, also after they leave`() {
        val expense = saveExpense(group, ama to 500L, kofi to 500L)
        val membership =
            groupMemberRepository.findByGroupIdAndUserIdAndStatus(group.id, ama.id, MemberStatus.ACTIVE)!!
        membership.status = MemberStatus.LEFT
        membership.leftAt = Instant.now()
        groupMemberRepository.save(membership)

        getExpense(kofi, expense.id).andExpect {
            status { isOk() }
            jsonPath("$.createdBy.id") { value(ama.id.toString()) }
            jsonPath("$.createdBy.displayName") { value("Ama") }
        }
    }

    @Test
    fun `an expense in an archived group can be viewed`() {
        val expense = saveExpense(group, ama to 500L, kofi to 500L)
        group.status = GroupStatus.ARCHIVED
        groupRepository.save(group)

        getExpense(ama, expense.id).andExpect { status { isOk() } }
    }

    @Test
    fun `an expense that is missing or in another group gives 404`() {
        val otherExpense = saveExpense(createGroup(ama), ama to 500L)

        listOf(otherExpense.id, UUID.randomUUID()).forEach { id ->
            getExpense(ama, id).andExpect {
                status { isNotFound() }
                jsonPath("$.error.code") { value("EXPENSE_NOT_FOUND") }
            }
        }
    }

    @Test
    fun `an outsider gets the same 403 whether or not the expense or group exists`() {
        val expense = saveExpense(group, ama to 500L, kofi to 500L)

        val responses =
            listOf(
                getExpense(outsider, expense.id),
                getExpense(outsider, UUID.randomUUID()),
                getExpense(outsider, expense.id, groupId = UUID.randomUUID()),
            ).map {
                it
                    .andExpect { status { isForbidden() } }
                    .andReturn()
                    .response.contentAsString
            }

        assertEquals(1, responses.distinct().size)
    }

    @Test
    fun `the number of queries does not grow with the number of shares`() {
        val others = (1..3).map { createUser("Member$it") }
        val bigGroup = createGroup(ama, kofi, *others.toTypedArray())
        val small = saveExpense(bigGroup, ama to 500L, kofi to 500L)
        val large = saveExpense(bigGroup, *(listOf(ama, kofi) + others).map { it to 200L }.toTypedArray())

        // A user's first request also updates their profile, so get that out of the way
        getExpense(ama, small.id, bigGroup.id).andExpect { status { isOk() } }

        assertEquals(queriesToGet(bigGroup, small), queriesToGet(bigGroup, large))
    }

    private fun queriesToGet(
        group: Group,
        expense: Expense,
    ): Long {
        val statistics = entityManagerFactory.unwrap(SessionFactory::class.java).statistics
        statistics.isStatisticsEnabled = true
        statistics.clear()
        try {
            getExpense(ama, expense.id, group.id).andExpect { status { isOk() } }
            return statistics.prepareStatementCount
        } finally {
            statistics.isStatisticsEnabled = false
        }
    }

    private fun getExpense(
        user: TestUser,
        expenseId: UUID,
        groupId: UUID = group.id,
    ): ResultActionsDsl =
        mockMvc.get("/api/v1/groups/$groupId/expenses/$expenseId") {
            header("Authorization", user.bearer)
        }

    private fun saveExpense(
        group: Group,
        vararg shares: Pair<TestUser, Long>,
    ): Expense =
        // The expense, who paid it and its shares are saved together, as the database checks they add up
        transactionTemplate.execute {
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
                        receiptKey = null,
                        createdBy = ama.user,
                    ),
                )
            expenseSplitRepository.saveAll(
                shares.map { (user, amount) ->
                    ExpenseSplit(
                        expense = expense,
                        user = user.user,
                        amount = amount,
                        targetCurrency = "EUR",
                        exchangeRate = BigDecimal("0.9"),
                    )
                },
            )
            expensePayerRepository.save(
                ExpensePayer(expense = expense, user = ama.user, amount = expense.amount, originalAmount = expense.amount),
            )
            expense
        }!!
}
