package com.devspace.fairshareapi.expenses.repository

import com.devspace.fairshareapi.BaseIntegrationTest
import com.devspace.fairshareapi.expenses.domain.Expense
import com.devspace.fairshareapi.expenses.domain.SplitType
import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.groups.repository.GroupRepository
import com.devspace.fairshareapi.users.domain.User
import com.devspace.fairshareapi.users.repository.UserRepository
import jakarta.persistence.EntityManager
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@SpringBootTest
@Transactional
class ExpenseSoftDeleteFilterTest : BaseIntegrationTest() {
    @Autowired
    lateinit var expenseRepository: ExpenseRepository

    @Autowired
    lateinit var groupRepository: GroupRepository

    @Autowired
    lateinit var userRepository: UserRepository

    @Autowired
    lateinit var entityManager: EntityManager

    private lateinit var testGroup: Group
    private lateinit var payer: User
    private lateinit var createdBy: User

    @BeforeEach
    fun setup() {
        expenseRepository.deleteAll()
        groupRepository.deleteAll()
        userRepository.deleteAll()
        entityManager.flush()
        entityManager.clear()

        val user =
            userRepository.save(
                User(
                    email = "test@example.com",
                    displayName = "Test User",
                    defaultCurrency = "USD",
                ),
            )

        val group =
            groupRepository.save(
                Group(
                    name = "Test Group",
                    currency = "USD",
                    createdBy = user,
                ),
            )

        entityManager.flush()
        entityManager.clear()

        this.testGroup = group
        this.payer = user
        this.createdBy = user
    }

    @Test
    fun `soft deleted expense is excluded from standard queries`() {
        val active = expenseRepository.save(buildExpense(deletedAt = null))
        val deleted = expenseRepository.save(buildExpense(deletedAt = Instant.now()))

        entityManager.flush()
        entityManager.clear()

        val results = expenseRepository.findAllByGroupId(testGroup.id)

        assertEquals(1, results.size)
        assertEquals(active.id, results.first().id)
        assertTrue(results.none { it.id == deleted.id })
    }

    @Test
    fun `soft deleted expense is included when querying with includeDeleted`() {
        val active = expenseRepository.save(buildExpense(deletedAt = null))
        val deleted = expenseRepository.save(buildExpense(deletedAt = Instant.now()))

        entityManager.flush()
        entityManager.clear()

        val results = expenseRepository.findAllByGroupIdIncludingDeleted(testGroup.id)

        assertEquals(2, results.size)
        assertTrue(results.map { it.id }.containsAll(listOf(active.id, deleted.id)))
    }

    @Test
    fun `findById excludes soft deleted expense`() {
        val deleted = expenseRepository.save(buildExpense(deletedAt = Instant.now()))

        entityManager.flush()
        entityManager.clear()

        val result = expenseRepository.findByIdAndGroupId(deleted.id, testGroup.id)

        assertNull(result)
    }

    @Test
    fun `findById returns active expense`() {
        val active = expenseRepository.save(buildExpense(deletedAt = null))

        entityManager.flush()
        entityManager.clear()

        val result = expenseRepository.findByIdAndGroupId(active.id, testGroup.id)

        assertNotNull(result)
        assertEquals(active.id, result.id)
    }

    @Test
    fun `multiple active expenses all returned and deleted ones excluded`() {
        repeat(3) { expenseRepository.save(buildExpense(deletedAt = null)) }
        repeat(2) { expenseRepository.save(buildExpense(deletedAt = Instant.now())) }

        entityManager.flush()
        entityManager.clear()

        val results = expenseRepository.findAllByGroupId(testGroup.id)

        assertEquals(3, results.size)
        assertTrue(results.all { it.deletedAt == null })
    }

    @Test
    fun `expenses from other groups are not returned`() {
        expenseRepository.save(buildExpense(deletedAt = null))

        entityManager.flush()
        entityManager.clear()

        val otherGroupId = UUID.randomUUID()
        val results = expenseRepository.findAllByGroupId(otherGroupId)

        assertEquals(0, results.size)
    }

    private fun buildExpense(deletedAt: Instant?) =
        Expense(
            group = testGroup,
            payer = payer,
            title = "Test Expense",
            amount = 5000L,
            splitType = SplitType.EQUAL,
            category = null,
            expenseDate = LocalDate.now(),
            notes = null,
            receiptKey = null,
            createdBy = createdBy,
            deletedAt = deletedAt,
        )
}
