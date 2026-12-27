package com.devspace.fairshareapi.expenses.controller

import com.devspace.fairshareapi.expenses.balances.service.BalanceService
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
import com.devspace.fairshareapi.notifications.shown
import com.devspace.fairshareapi.shared.countQueries
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import jakarta.persistence.EntityManagerFactory
import org.hamcrest.Matchers.containsString
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.transaction.support.TransactionTemplate
import java.math.BigDecimal
import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

class ExpenseDeleteIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var expenseRepository: ExpenseRepository

    @Autowired
    private lateinit var expenseSplitRepository: ExpenseSplitRepository

    @Autowired
    private lateinit var expensePayerRepository: ExpensePayerRepository

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    @Autowired
    private lateinit var balanceService: BalanceService

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var entityManagerFactory: EntityManagerFactory

    // Ama is the admin; Kofi and Yaw are members
    private lateinit var ama: TestUser
    private lateinit var kofi: TestUser
    private lateinit var yaw: TestUser
    private lateinit var outsider: TestUser
    private lateinit var group: Group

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
    fun `the person who added it can delete it, and the row and shares stay`() {
        val expense = saveExpense(payer = kofi, createdBy = kofi, kofi to 500L, yaw to 500L)

        deleteExpense(kofi, expense.id).andExpect { status { isNoContent() } }

        assertNotNull(deletedAt(expense.id))
        assertEquals(2, splitCount(expense.id))
    }

    @Test
    fun `an admin can delete an expense someone else added`() {
        val expense = saveExpense(payer = kofi, createdBy = kofi, kofi to 500L, yaw to 500L)

        deleteExpense(ama, expense.id).andExpect { status { isNoContent() } }

        assertNotNull(deletedAt(expense.id))
    }

    @Test
    fun `another member cannot delete it`() {
        val expense = saveExpense(payer = kofi, createdBy = kofi, kofi to 500L, yaw to 500L)

        deleteExpense(yaw, expense.id).andExpect {
            status { isForbidden() }
            jsonPath("$.error.code") { value("ACCESS_DENIED") }
        }

        assertNull(deletedAt(expense.id))
    }

    @Test
    fun `an outsider gets the same 403 whether or not the expense or group exists`() {
        val expense = saveExpense(payer = kofi, createdBy = kofi, kofi to 500L, yaw to 500L)

        val responses =
            listOf(
                deleteExpense(outsider, expense.id),
                deleteExpense(outsider, UUID.randomUUID()),
                deleteExpense(outsider, expense.id, groupId = UUID.randomUUID()),
            ).map {
                it
                    .andExpect { status { isForbidden() } }
                    .andReturn()
                    .response.contentAsString
            }

        assertEquals(1, responses.distinct().size)
        assertNull(deletedAt(expense.id))
    }

    @Test
    fun `an expense that is missing, in another group or already deleted gives 404`() {
        val otherGroupExpense = saveExpense(payer = ama, createdBy = ama, ama to 500L, group = createGroup(ama))
        val deleted = saveExpense(payer = ama, createdBy = ama, ama to 500L, kofi to 500L)
        deleteExpense(ama, deleted.id).andExpect { status { isNoContent() } }

        listOf(otherGroupExpense.id, UUID.randomUUID(), deleted.id).forEach { id ->
            deleteExpense(ama, id).andExpect {
                status { isNotFound() }
                jsonPath("$.error.code") { value("EXPENSE_NOT_FOUND") }
            }
        }
        assertNull(deletedAt(otherGroupExpense.id))
    }

    @Test
    fun `an expense in an archived group cannot be deleted`() {
        val expense = saveExpense(payer = ama, createdBy = ama, ama to 500L, kofi to 500L)
        group.status = GroupStatus.ARCHIVED
        groupRepository.save(group)

        deleteExpense(ama, expense.id).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("ARCHIVED_GROUP") }
        }
        assertNull(deletedAt(expense.id))
    }

    @Test
    fun `a deleted expense can still be viewed and is listed only when asked for`() {
        val expense = saveExpense(payer = ama, createdBy = ama, ama to 500L, kofi to 500L)

        deleteExpense(ama, expense.id).andExpect { status { isNoContent() } }

        mockMvc
            .get("/api/v1/groups/${group.id}/expenses/${expense.id}") { header("Authorization", kofi.bearer) }
            .andExpect {
                status { isOk() }
                jsonPath("$.deleted") { value(true) }
                jsonPath("$.splits.length()") { value(2) }
            }
        mockMvc
            .get("/api/v1/groups/${group.id}/expenses") { header("Authorization", kofi.bearer) }
            .andExpect { jsonPath("$.content.length()") { value(0) } }
        mockMvc
            .get("/api/v1/groups/${group.id}/expenses?includeDeleted=true") { header("Authorization", kofi.bearer) }
            .andExpect {
                jsonPath("$.content.length()") { value(1) }
                jsonPath("$.content[0].deleted") { value(true) }
            }
    }

    @Test
    fun `a deleted expense says who deleted it and when`() {
        val expense = saveExpense(payer = kofi, createdBy = kofi, kofi to 500L, yaw to 500L)
        read(yaw, "/${expense.id}").andExpect {
            jsonPath("$.deletedBy") { value(null) }
            jsonPath("$.deletedAt") { value(null) }
        }

        deleteExpense(ama, expense.id).andExpect { status { isNoContent() } }

        read(yaw, "/${expense.id}").andExpect {
            jsonPath("$.deletedBy.id") { value(ama.id.toString()) }
            jsonPath("$.deletedBy.displayName") { value("Ama") }
            jsonPath("$.deletedAt") { isNotEmpty() }
        }
        read(yaw, "?includeDeleted=true").andExpect {
            jsonPath("$.content[0].deletedBy.displayName") { value("Ama") }
            jsonPath("$.content[0].deletedAt") { isNotEmpty() }
        }
    }

    @Test
    fun `listing deleted expenses takes the same number of queries however many people deleted them`() {
        fun addAndDelete(by: TestUser) =
            deleteExpense(by, saveExpense(payer = ama, createdBy = by, ama to 500L, yaw to 500L).id).andExpect { status { isNoContent() } }

        fun count() = entityManagerFactory.countQueries { read(ama, "?includeDeleted=true").andExpect { status { isOk() } } }
        addAndDelete(ama)
        // Someone's first request ever also links their account
        count()
        val withOne = count()

        listOf(kofi, yaw).forEach { addAndDelete(it) }

        assertEquals(withOne, count())
    }

    @Test
    fun `balances ignore a deleted expense, so a member who only owed for it can leave`() {
        val expense = saveExpense(payer = ama, createdBy = ama, ama to 500L, kofi to 500L)
        assertEquals(-500L, balanceService.getDerivedBalance(group.id, kofi.id))

        deleteExpense(ama, expense.id).andExpect { status { isNoContent() } }

        assertEquals(0L, balanceService.getDerivedBalance(group.id, ama.id))
        assertEquals(0L, balanceService.getDerivedBalance(group.id, kofi.id))
        mockMvc
            .post("/api/v1/groups/${group.id}/leave") { header("Authorization", kofi.bearer) }
            .andExpect { status { isNoContent() } }
    }

    @Test
    fun `balances are right after a delete that follows a confirmed settlement`() {
        saveExpense(payer = ama, createdBy = ama, ama to 500L, kofi to 500L)
        val second = saveExpense(payer = ama, createdBy = ama, ama to 300L, kofi to 300L)
        // Settlements can't be created through the API yet (#54), so insert one directly
        insertConfirmedSettlement(payer = kofi, recipient = ama, amount = 300L)
        assertEquals(-500L, balanceService.getDerivedBalance(group.id, kofi.id))

        deleteExpense(ama, second.id).andExpect { status { isNoContent() } }

        // Kofi owed 500 for the first expense and has paid 300
        assertEquals(-200L, balanceService.getDerivedBalance(group.id, kofi.id))
        assertEquals(200L, balanceService.getDerivedBalance(group.id, ama.id))
    }

    @Test
    fun `a delete is refused when a participant who has left would have their balance changed`() {
        val expense = saveExpense(payer = ama, createdBy = ama, ama to 500L, kofi to 500L)
        setStatus(kofi, MemberStatus.LEFT)

        deleteExpense(ama, expense.id).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("BUSINESS_RULE_VIOLATION") }
            jsonPath("$.error.message", containsString("Kofi"))
        }
        assertNull(deletedAt(expense.id))
    }

    @Test
    fun `a delete is refused when a payer who was removed would have their balance changed`() {
        val expense = saveExpense(payer = kofi, createdBy = kofi, ama to 500L, yaw to 500L)
        setStatus(kofi, MemberStatus.REMOVED)

        deleteExpense(ama, expense.id).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("BUSINESS_RULE_VIOLATION") }
            jsonPath("$.error.message", containsString("Kofi"))
        }
        assertNull(deletedAt(expense.id))
    }

    @Test
    fun `a delete goes through when a former member's balance would not change`() {
        // Kofi paid for his own share only, so deleting it leaves his balance as it is
        val expense = saveExpense(payer = kofi, createdBy = kofi, kofi to 500L)
        setStatus(kofi, MemberStatus.LEFT)

        deleteExpense(ama, expense.id).andExpect { status { isNoContent() } }

        assertNotNull(deletedAt(expense.id))
    }

    @Test
    fun `a delete writes one audit entry by the person who deleted it`() {
        val expense = saveExpense(payer = kofi, createdBy = kofi, kofi to 500L, yaw to 500L)

        deleteExpense(ama, expense.id).andExpect { status { isNoContent() } }

        val actors =
            jdbcTemplate.queryForList(
                "SELECT actor_id FROM audit_logs WHERE action = 'EXPENSE_DELETED' AND resource_id = ?",
                UUID::class.java,
                expense.id,
            )
        assertEquals(listOf(ama.id), actors)
    }

    @Test
    fun `active people in the expense are notified, except the person who deleted it`() {
        // Ama (admin) deletes; Kofi paid; Yaw has a share; Efua is in the group but not the expense
        val efua = createUser("Efua")
        val bigGroup = createGroup(ama, kofi, yaw, efua)
        val expense =
            saveExpense(payer = kofi, createdBy = kofi, ama to 300L, kofi to 300L, yaw to 400L, group = bigGroup)

        deleteExpense(ama, expense.id, groupId = bigGroup.id).andExpect { status { isNoContent() } }

        val recipients =
            jdbcTemplate
                .queryForList(
                    "SELECT user_id FROM notifications WHERE type = 'EXPENSE_DELETED' AND resource_id = ?",
                    UUID::class.java,
                    expense.id,
                ).toSet()
        assertEquals(setOf(kofi.id, yaw.id), recipients)
        assertEquals(
            listOf("Ama deleted Dinner|It was USD 10.00"),
            jdbcTemplate
                .queryForList(
                    "SELECT DISTINCT ${shown(
                        "title",
                    )} || '|' || ${shown("body")} FROM notifications WHERE type = 'EXPENSE_DELETED' AND resource_id = ?",
                    String::class.java,
                    expense.id,
                ),
        )
    }

    private fun deleteExpense(
        user: TestUser,
        expenseId: UUID,
        groupId: UUID = group.id,
    ): ResultActionsDsl =
        mockMvc.delete("/api/v1/groups/$groupId/expenses/$expenseId") {
            header("Authorization", user.bearer)
        }

    private fun read(
        user: TestUser,
        path: String,
    ): ResultActionsDsl = mockMvc.get("/api/v1/groups/${group.id}/expenses$path") { header("Authorization", user.bearer) }

    private fun deletedAt(expenseId: UUID): Timestamp? =
        jdbcTemplate.queryForObject("SELECT deleted_at FROM expenses WHERE id = ?", Timestamp::class.java, expenseId)

    private fun splitCount(expenseId: UUID): Int =
        jdbcTemplate.queryForObject("SELECT COUNT(*) FROM expense_splits WHERE expense_id = ?", Int::class.java, expenseId)!!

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

    private fun saveExpense(
        payer: TestUser,
        createdBy: TestUser,
        vararg shares: Pair<TestUser, Long>,
        group: Group = this.group,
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
                        createdBy = createdBy.user,
                    ),
                )
            expenseSplitRepository.saveAll(
                shares.map { (user, amount) ->
                    ExpenseSplit(
                        expense = expense,
                        user = user.user,
                        amount = amount,
                        targetCurrency = "USD",
                        exchangeRate = BigDecimal.ONE,
                    )
                },
            )
            expensePayerRepository.save(
                ExpensePayer(expense = expense, user = payer.user, amount = expense.amount, originalAmount = expense.amount),
            )
            expense
        }!!
}
