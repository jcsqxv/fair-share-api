package com.devspace.fairshareapi.expenses.service

import com.devspace.fairshareapi.BaseIntegrationTest
import com.devspace.fairshareapi.expenses.domain.Expense
import com.devspace.fairshareapi.expenses.domain.ExpensePayer
import com.devspace.fairshareapi.expenses.domain.ExpenseSplit
import com.devspace.fairshareapi.expenses.domain.SplitType
import com.devspace.fairshareapi.expenses.dto.ExpenseFilterRequest
import com.devspace.fairshareapi.expenses.repository.ExpensePayerRepository
import com.devspace.fairshareapi.expenses.repository.ExpenseRepository
import com.devspace.fairshareapi.expenses.repository.ExpenseSplitRepository
import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.groups.domain.GroupMember
import com.devspace.fairshareapi.groups.domain.MemberRole
import com.devspace.fairshareapi.groups.domain.MemberStatus
import com.devspace.fairshareapi.groups.repository.GroupMemberRepository
import com.devspace.fairshareapi.groups.repository.GroupRepository
import com.devspace.fairshareapi.shared.exception.UnauthorizedException
import com.devspace.fairshareapi.shared.security.CurrentUserProvider
import com.devspace.fairshareapi.users.domain.User
import com.devspace.fairshareapi.users.repository.UserRepository
import jakarta.persistence.EntityManager
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.Sort
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@SpringBootTest
@Transactional
class ExpenseListIntegrationTest : BaseIntegrationTest() {
    @Autowired
    lateinit var expenseService: ExpenseService

    @Autowired
    lateinit var expenseRepository: ExpenseRepository

    @Autowired
    lateinit var expenseSplitRepository: ExpenseSplitRepository

    @Autowired
    lateinit var expensePayerRepository: ExpensePayerRepository

    @Autowired
    lateinit var groupRepository: GroupRepository

    @Autowired
    lateinit var groupMemberRepository: GroupMemberRepository

    @Autowired
    lateinit var userRepository: UserRepository

    @Autowired
    lateinit var entityManager: EntityManager

    @MockitoBean
    lateinit var currentUserProvider: CurrentUserProvider

    private lateinit var group: Group
    private lateinit var member1: User
    private lateinit var member2: User
    private lateinit var nonMember: User

    @BeforeEach
    fun setup() {
        expenseSplitRepository.deleteAll()
        expenseRepository.deleteAll()
        groupMemberRepository.deleteAll()
        groupRepository.deleteAll()
        userRepository.deleteAll()

        member1 = userRepository.save(User(email = "member1@test.com", displayName = "Member 1"))
        member2 = userRepository.save(User(email = "member2@test.com", displayName = "Member 2"))
        nonMember = userRepository.save(User(email = "nonmember@test.com", displayName = "Non Member"))

        group = groupRepository.save(Group(name = "Test Group", currency = "USD", createdBy = member1))

        groupMemberRepository.save(GroupMember(group = group, user = member1, role = MemberRole.ADMIN, status = MemberStatus.ACTIVE))
        groupMemberRepository.save(GroupMember(group = group, user = member2, role = MemberRole.MEMBER, status = MemberStatus.ACTIVE))

        entityManager.flush()
        entityManager.clear()

        whenever(currentUserProvider.getAuthenticatedUserId()).thenReturn(member1.id)
    }

    @Test
    fun `excludes soft-deleted expenses by default and includes them when includeDeleted=true`() {
        val activeExp = saveExpense("Groceries", 10000L, member1, category = "Food", expenseDate = LocalDate.now(), deletedAt = null)
        val deletedExp = saveExpense("Snacks", 2000L, member1, category = "Food", expenseDate = LocalDate.now(), deletedAt = Instant.now())

        entityManager.flush()
        entityManager.clear()

        val defaultPage =
            expenseService.getExpenses(
                groupId = group.id,
                filter = ExpenseFilterRequest(),
                pageable = PageRequest.of(0, 20),
            )

        assertEquals(1, defaultPage.totalElements)
        assertEquals(activeExp.id, defaultPage.content.first().id)
        assertFalse(defaultPage.content.first().deleted)

        val withDeletedPage =
            expenseService.getExpenses(
                groupId = group.id,
                filter = ExpenseFilterRequest(includeDeleted = true),
                pageable = PageRequest.of(0, 20),
            )

        assertEquals(2, withDeletedPage.totalElements)
        val deletedDto = withDeletedPage.content.first { it.id == deletedExp.id }
        assertTrue(deletedDto.deleted)
    }

    @Test
    fun `filters expenses by category`() {
        saveExpense("Dinner", 5000L, member1, category = "Food")
        saveExpense("Taxi", 2000L, member1, category = "Transport")

        entityManager.flush()
        entityManager.clear()

        val foodPage =
            expenseService.getExpenses(
                groupId = group.id,
                filter = ExpenseFilterRequest(category = "Food"),
                pageable = PageRequest.of(0, 20),
            )

        assertEquals(1, foodPage.totalElements)
        assertEquals("Dinner", foodPage.content.first().title)
    }

    @Test
    fun `the category filter ignores case and surrounding spaces, and counts every match`() {
        saveExpense("Dinner", 5000L, member1, category = "Food")
        saveExpense("Lunch", 3000L, member1, category = "FOOD")
        saveExpense("Snacks", 1000L, member1, category = "food")
        saveExpense("Taxi", 2000L, member1, category = "Transport")

        entityManager.flush()
        entityManager.clear()

        listOf("food", "Food", " fOOd ").forEach { category ->
            // A page smaller than the matches, so the total comes from the count query
            val page =
                expenseService.getExpenses(
                    groupId = group.id,
                    filter = ExpenseFilterRequest(category = category),
                    pageable = PageRequest.of(0, 2),
                )

            assertEquals(2, page.content.size, "page for '$category'")
            assertEquals(3, page.totalElements, "total for '$category'")
        }
    }

    @Test
    fun `the category filter ignores the case of accented letters`() {
        saveExpense("Coffee", 5000L, member1, category = "CAFÉ")

        entityManager.flush()
        entityManager.clear()

        val page =
            expenseService.getExpenses(
                groupId = group.id,
                filter = ExpenseFilterRequest(category = "café"),
                pageable = PageRequest.of(0, 20),
            )

        assertEquals(listOf("Coffee"), page.content.map { it.title })
    }

    @Test
    fun `filters expenses by payerId`() {
        saveExpense("Dinner", 5000L, member1)
        saveExpense("Movie", 3000L, member2)

        entityManager.flush()
        entityManager.clear()

        val member2Page =
            expenseService.getExpenses(
                groupId = group.id,
                filter = ExpenseFilterRequest(payerId = member2.id),
                pageable = PageRequest.of(0, 20),
            )

        assertEquals(1, member2Page.totalElements)
        assertEquals("Movie", member2Page.content.first().title)
        assertEquals(
            listOf(member2.id),
            member2Page.content
                .first()
                .payers
                .map { it.userId },
        )
    }

    @Test
    fun `filters expenses by date range`() {
        val today = LocalDate.now()
        saveExpense("Old Expense", 1000L, member1, expenseDate = today.minusDays(10))
        saveExpense("Mid Expense", 2000L, member1, expenseDate = today.minusDays(5))
        saveExpense("New Expense", 3000L, member1, expenseDate = today)

        entityManager.flush()
        entityManager.clear()

        val rangePage =
            expenseService.getExpenses(
                groupId = group.id,
                filter = ExpenseFilterRequest(fromDate = today.minusDays(6), toDate = today.minusDays(1)),
                pageable = PageRequest.of(0, 20),
            )

        assertEquals(1, rangePage.totalElements)
        assertEquals("Mid Expense", rangePage.content.first().title)
    }

    @Test
    fun `computes yourShare correctly for participant and zero for non-participant`() {
        val expenseWithShare = saveExpense("Shared Dinner", 10000L, member1)
        saveSplit(expenseWithShare, member1, 5000L)
        saveSplit(expenseWithShare, member2, 5000L)

        val expenseWithoutShare = saveExpense("Solo Coffee", 500L, member2)
        saveSplit(expenseWithoutShare, member2, 500L)

        entityManager.flush()
        entityManager.clear()

        val page =
            expenseService.getExpenses(
                groupId = group.id,
                filter = ExpenseFilterRequest(),
                pageable = PageRequest.of(0, 20, Sort.by(Sort.Direction.DESC, "expenseDate")),
            )

        assertEquals(2, page.totalElements)

        val sharedDto = page.content.first { it.id == expenseWithShare.id }
        assertEquals(5000L, sharedDto.yourShare)

        val soloDto = page.content.first { it.id == expenseWithoutShare.id }
        assertEquals(0L, soloDto.yourShare)
    }

    @Test
    fun `caps page size to maximum 100`() {
        repeat(5) { saveExpense("Expense $it", 1000L, member1) }

        entityManager.flush()
        entityManager.clear()

        val page =
            expenseService.getExpenses(
                groupId = group.id,
                filter = ExpenseFilterRequest(),
                pageable = PageRequest.of(0, 200),
            )

        assertEquals(100, page.pageable.pageSize)
        assertEquals(5, page.totalElements)
    }

    @Test
    fun `returns empty page when no expenses match the filter`() {
        saveExpense("Groceries", 5000L, member1, category = "Food")

        entityManager.flush()
        entityManager.clear()

        val emptyPage =
            expenseService.getExpenses(
                groupId = group.id,
                filter = ExpenseFilterRequest(category = "NonExistentCategory"),
                pageable = PageRequest.of(0, 20),
            )

        assertTrue(emptyPage.isEmpty)
        assertEquals(0, emptyPage.totalElements)
    }

    @Test
    fun `ignores blank category filter`() {
        saveExpense("Groceries", 5000L, member1, category = "Food")

        entityManager.flush()
        entityManager.clear()

        val page =
            expenseService.getExpenses(
                groupId = group.id,
                filter = ExpenseFilterRequest(category = "   "),
                pageable = PageRequest.of(0, 20),
            )

        assertEquals(1, page.totalElements)
    }

    @Test
    fun `throws UnauthorizedException when user is not an active member`() {
        whenever(currentUserProvider.getAuthenticatedUserId()).thenReturn(nonMember.id)

        assertThrows<UnauthorizedException> {
            expenseService.getExpenses(
                groupId = group.id,
                filter = ExpenseFilterRequest(),
                pageable = PageRequest.of(0, 20),
            )
        }
    }

    private fun saveExpense(
        title: String,
        amount: Long,
        payer: User,
        category: String? = null,
        expenseDate: LocalDate = LocalDate.now(),
        deletedAt: Instant? = null,
    ): Expense {
        val expense =
            expenseRepository.save(
                Expense(
                    group = group,
                    title = title,
                    amount = amount,
                    splitType = SplitType.EQUAL,
                    category = category,
                    expenseDate = expenseDate,
                    notes = null,
                    receiptKey = null,
                    createdBy = member1,
                    deletedAt = deletedAt,
                ),
            )
        expensePayerRepository.save(ExpensePayer(expense = expense, user = payer, amount = amount, originalAmount = amount))
        return expense
    }

    private fun saveSplit(
        expense: Expense,
        user: User,
        amount: Long,
    ): ExpenseSplit =
        expenseSplitRepository.save(
            ExpenseSplit(
                expense = expense,
                user = user,
                amount = amount,
                targetCurrency = "USD",
                exchangeRate = BigDecimal.ONE,
            ),
        )
}
