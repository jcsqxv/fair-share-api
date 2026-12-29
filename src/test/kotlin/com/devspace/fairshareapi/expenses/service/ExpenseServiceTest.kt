package com.devspace.fairshareapi.expenses.service

import com.devspace.fairshareapi.audit.domain.AuditAction
import com.devspace.fairshareapi.audit.domain.AuditResourceType
import com.devspace.fairshareapi.audit.service.AuditLogService
import com.devspace.fairshareapi.currencies.service.ExchangeRateService
import com.devspace.fairshareapi.expenses.domain.Expense
import com.devspace.fairshareapi.expenses.domain.ExpenseSplit
import com.devspace.fairshareapi.expenses.domain.SplitType
import com.devspace.fairshareapi.expenses.dto.ExpensePayerRequestDTO
import com.devspace.fairshareapi.expenses.dto.ExpenseRequest
import com.devspace.fairshareapi.expenses.dto.ExpenseSplitRequestDTO
import com.devspace.fairshareapi.expenses.repository.ExpensePayerRepository
import com.devspace.fairshareapi.expenses.repository.ExpenseRepository
import com.devspace.fairshareapi.expenses.repository.ExpenseSplitRepository
import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.groups.domain.GroupMember
import com.devspace.fairshareapi.groups.domain.GroupStatus
import com.devspace.fairshareapi.groups.domain.MemberRole
import com.devspace.fairshareapi.groups.domain.MemberStatus
import com.devspace.fairshareapi.groups.service.GroupService
import com.devspace.fairshareapi.notifications.domain.NotificationType
import com.devspace.fairshareapi.notifications.domain.ResourceType
import com.devspace.fairshareapi.notifications.service.NotificationService
import com.devspace.fairshareapi.shared.exception.ArchivedGroupException
import com.devspace.fairshareapi.shared.exception.BusinessRuleException
import com.devspace.fairshareapi.shared.exception.SplitAmountMismatchException
import com.devspace.fairshareapi.shared.exception.UnauthorizedException
import com.devspace.fairshareapi.shared.storage.ImageUrls
import com.devspace.fairshareapi.users.domain.User
import com.devspace.fairshareapi.users.service.UserService
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

class ExpenseServiceTest {
    private val expenseRepository: ExpenseRepository = mock()
    private val expenseSplitRepository: ExpenseSplitRepository = mock()
    private val expensePayerRepository: ExpensePayerRepository = mock()
    private val groupService: GroupService = mock()
    private val userService: UserService = mock()
    private val auditLogService: AuditLogService = mock()
    private val notificationService: NotificationService = mock()
    private val exchangeRateService: ExchangeRateService = mock()

    private lateinit var service: ExpenseService

    private val owner = buildUser("owner@example.com")
    private val member1 = buildUser("member1@example.com")
    private val member2 = buildUser("member2@example.com")

    @BeforeEach
    fun setup() {
        service =
            ExpenseService(
                expenseRepository,
                expenseSplitRepository,
                expensePayerRepository,
                mock(),
                mock(),
                mock(),
                groupService,
                userService,
                mock(),
                auditLogService,
                notificationService,
                exchangeRateService,
                ImageUrls(mock()),
                mock(),
                mock(),
            )
        whenever(userService.getAuthenticatedUser()).thenReturn(owner)
        whenever(groupService.isActiveMember(any(), eq(owner.id))).thenReturn(true)
        whenever(groupService.internalGetGroupCurrency(any())).thenReturn("USD")
    }

    @Test
    fun `createExpense rejects a caller who is not an active member before anything else`() {
        val group = buildGroup()
        whenever(groupService.isActiveMember(group.id, owner.id)).thenReturn(false)

        val request =
            ExpenseRequest(
                title = "Dinner",
                amount = 100L,
                payers = listOf(ExpensePayerRequestDTO(member1.id)),
                expenseDate = LocalDate.now(),
                splitType = SplitType.EQUAL,
                splits = listOf(ExpenseSplitRequestDTO(member1.id)),
            )

        assertThrows<UnauthorizedException> {
            service.createExpense(group.id, request)
        }
        verify(groupService, never()).internalLockGroup(any())
        verify(expenseRepository, never()).save(any())
    }

    @Test
    fun `createExpense with EQUAL split distributes remainder correctly`() {
        val group = buildGroup()
        val mOwner = buildGroupMember(group, owner)
        val m1 = buildGroupMember(group, member1)
        val m2 = buildGroupMember(group, member2)

        whenever(groupService.internalLockGroup(group.id)).thenReturn(group)
        whenever(groupService.internalGetActiveGroupMembers(group.id))
            .thenReturn(listOf(mOwner, m1, m2))

        whenever(expenseRepository.save(any<Expense>())).thenAnswer { it.arguments[0] as Expense }
        whenever(expenseSplitRepository.saveAll(any<List<ExpenseSplit>>())).thenAnswer { it.arguments[0] }

        val request =
            ExpenseRequest(
                title = "Dinner",
                amount = 100L,
                payers = listOf(ExpensePayerRequestDTO(owner.id)),
                expenseDate = LocalDate.now(),
                splitType = SplitType.EQUAL,
                splits =
                    listOf(
                        ExpenseSplitRequestDTO(owner.id),
                        ExpenseSplitRequestDTO(member1.id),
                        ExpenseSplitRequestDTO(member2.id),
                    ),
            )

        service.createExpense(group.id, request)

        val splitsCaptor = argumentCaptor<List<ExpenseSplit>>()
        verify(expenseSplitRepository).saveAll(splitsCaptor.capture())
        val savedSplits = splitsCaptor.firstValue

        assertThat(savedSplits).hasSize(3)
        // 100 / 3 = 33 remainder 1. First gets 34, others get 33
        assertThat(savedSplits[0].amount).isEqualTo(34L)
        assertThat(savedSplits[1].amount).isEqualTo(33L)
        assertThat(savedSplits[2].amount).isEqualTo(33L)

        verify(auditLogService).log(
            eq(group.id),
            eq(AuditAction.EXPENSE_CREATED),
            eq(AuditResourceType.EXPENSE),
            anyOrNull(),
            anyOrNull(),
            anyOrNull(),
            eq(owner.id),
        )

        verify(notificationService).notify(
            any(),
            eq(NotificationType.EXPENSE_ADDED),
            any(),
            eq(group.id),
            eq(ResourceType.EXPENSE),
            any(),
        )
    }

    @Test
    fun `createExpense with EXACT split works when sum matches`() {
        val group = buildGroup()
        val mOwner = buildGroupMember(group, owner)
        val m1 = buildGroupMember(group, member1)

        whenever(groupService.internalLockGroup(group.id)).thenReturn(group)
        whenever(groupService.internalGetActiveGroupMembers(group.id))
            .thenReturn(listOf(mOwner, m1))

        whenever(expenseRepository.save(any<Expense>())).thenAnswer { it.arguments[0] as Expense }
        whenever(expenseSplitRepository.saveAll(any<List<ExpenseSplit>>())).thenAnswer { it.arguments[0] }

        val request =
            ExpenseRequest(
                title = "Dinner",
                amount = 150L,
                payers = listOf(ExpensePayerRequestDTO(owner.id)),
                expenseDate = LocalDate.now(),
                splitType = SplitType.EXACT,
                splits =
                    listOf(
                        ExpenseSplitRequestDTO(owner.id, 100L),
                        ExpenseSplitRequestDTO(member1.id, 50L),
                    ),
            )

        val result = service.createExpense(group.id, request)

        assertThat(result.splits).hasSize(2)
        assertThat(result.splits.find { it.userId == owner.id }?.groupAmount).isEqualTo(100L)
        assertThat(result.splits.find { it.userId == member1.id }?.groupAmount).isEqualTo(50L)
    }

    @Test
    fun `createExpense with EXACT split throws SplitAmountMismatchException when sum does not match`() {
        val group = buildGroup()
        val mOwner = buildGroupMember(group, owner)
        val m1 = buildGroupMember(group, member1)

        whenever(groupService.internalLockGroup(group.id)).thenReturn(group)
        whenever(groupService.internalGetActiveGroupMembers(group.id))
            .thenReturn(listOf(mOwner, m1))
        whenever(expenseRepository.save(any<Expense>())).thenAnswer { it.arguments[0] as Expense }

        val request =
            ExpenseRequest(
                title = "Dinner",
                amount = 150L, // Mismatch
                payers = listOf(ExpensePayerRequestDTO(owner.id)),
                expenseDate = LocalDate.now(),
                splitType = SplitType.EXACT,
                splits =
                    listOf(
                        ExpenseSplitRequestDTO(owner.id, 100L),
                        ExpenseSplitRequestDTO(member1.id, 40L),
                    ),
            )

        assertThrows<SplitAmountMismatchException> {
            service.createExpense(group.id, request)
        }
    }

    @Test
    fun `createExpense throws ArchivedGroupException for archived group`() {
        val group = buildGroup(status = GroupStatus.ARCHIVED)
        whenever(groupService.internalLockGroup(group.id)).thenReturn(group)

        val request =
            ExpenseRequest(
                title = "Dinner",
                amount = 100L,
                payers = listOf(ExpensePayerRequestDTO(owner.id)),
                expenseDate = LocalDate.now(),
                splitType = SplitType.EQUAL,
                splits = listOf(ExpenseSplitRequestDTO(owner.id)),
            )

        assertThrows<ArchivedGroupException> {
            service.createExpense(group.id, request)
        }
    }

    @Test
    fun `createExpense throws BusinessRuleException when expenseDate is too far in future`() {
        val group = buildGroup()
        whenever(groupService.internalLockGroup(group.id)).thenReturn(group)
        whenever(groupService.internalGetActiveGroupMembers(group.id)).thenReturn(emptyList())

        val request =
            ExpenseRequest(
                title = "Dinner",
                amount = 100L,
                payers = listOf(ExpensePayerRequestDTO(owner.id)),
                expenseDate = LocalDate.now().plusDays(2),
                splitType = SplitType.EQUAL,
                splits = listOf(ExpenseSplitRequestDTO(owner.id)),
            )

        assertThrows<BusinessRuleException> {
            service.createExpense(group.id, request)
        }
    }

    @Test
    fun `createExpense throws BusinessRuleException when payer is not active member`() {
        val group = buildGroup()
        val m1 = buildGroupMember(group, member1)

        whenever(groupService.internalLockGroup(group.id)).thenReturn(group)
        whenever(groupService.internalGetActiveGroupMembers(group.id)).thenReturn(listOf(m1))

        val request =
            ExpenseRequest(
                title = "Dinner",
                amount = 100L,
                payers = listOf(ExpensePayerRequestDTO(owner.id)), // Owner not active
                expenseDate = LocalDate.now(),
                splitType = SplitType.EQUAL,
                splits = listOf(ExpenseSplitRequestDTO(member1.id)),
            )

        val ex =
            assertThrows<BusinessRuleException> {
                service.createExpense(group.id, request)
            }
        assertThat(ex.message).contains("is not an active member of the group")
    }

    @Test
    fun `createExpense throws BusinessRuleException when a participant is not active member`() {
        val group = buildGroup()
        val mOwner = buildGroupMember(group, owner)

        whenever(groupService.internalLockGroup(group.id)).thenReturn(group)
        whenever(groupService.internalGetActiveGroupMembers(group.id)).thenReturn(listOf(mOwner))

        val request =
            ExpenseRequest(
                title = "Dinner",
                amount = 100L,
                payers = listOf(ExpensePayerRequestDTO(owner.id)),
                expenseDate = LocalDate.now(),
                splitType = SplitType.EQUAL,
                splits = listOf(ExpenseSplitRequestDTO(member1.id)), // member1 is not active
            )

        val ex =
            assertThrows<BusinessRuleException> {
                service.createExpense(group.id, request)
            }
        assertThat(ex.message).contains("is not an active member")
    }

    @Test
    fun `deleteExpense rejects a caller who is not an active member before looking up the expense`() {
        val group = buildGroup()
        whenever(userService.getAuthenticatedUserId()).thenReturn(owner.id)
        whenever(groupService.isActiveMember(group.id, owner.id)).thenReturn(false)

        assertThrows<UnauthorizedException> { service.deleteExpense(group.id, UUID.randomUUID()) }

        verify(groupService, never()).internalLockGroup(any())
        verify(expenseRepository, never()).findByIdAndGroupId(any(), any())
    }

    @Test
    fun `deleteExpense rejects a member who neither added the expense nor is an admin`() {
        val group = buildGroup()
        val expense = buildExpense(group, createdBy = member1)
        whenever(userService.getAuthenticatedUserId()).thenReturn(owner.id)
        whenever(groupService.internalGetActiveMember(group.id, owner.id)).thenReturn(buildGroupMember(group, owner))
        whenever(groupService.internalLockGroup(group.id)).thenReturn(group)
        whenever(expenseRepository.findByIdAndGroupId(expense.id, group.id)).thenReturn(expense)

        assertThrows<UnauthorizedException> { service.deleteExpense(group.id, expense.id) }

        assertThat(expense.deletedAt).isNull()
        verify(expenseRepository, never()).save(any())
    }

    @Test
    fun `deleteExpense refuses a change to a former member's balance and saves nothing`() {
        val group = buildGroup()
        val expense = buildExpense(group, createdBy = owner)
        val splits =
            listOf(owner, member1).map {
                ExpenseSplit(expense = expense, user = it, amount = 50L, targetCurrency = "USD", exchangeRate = BigDecimal.ONE)
            }
        whenever(userService.getAuthenticatedUserId()).thenReturn(owner.id)
        whenever(groupService.internalGetActiveMember(group.id, owner.id)).thenReturn(buildGroupMember(group, owner))
        whenever(groupService.internalLockGroup(group.id)).thenReturn(group)
        whenever(expenseRepository.findByIdAndGroupId(expense.id, group.id)).thenReturn(expense)
        whenever(expenseSplitRepository.findAllWithUserByExpenseId(expense.id)).thenReturn(splits)
        // member1 has left, so only the owner is still active
        whenever(groupService.internalGetActiveGroupMembers(group.id)).thenReturn(listOf(buildGroupMember(group, owner)))

        assertThrows<BusinessRuleException> { service.deleteExpense(group.id, expense.id) }

        assertThat(expense.deletedAt).isNull()
        verify(expenseRepository, never()).save(any())
        verify(auditLogService, never()).log(any(), any(), any(), any(), anyOrNull(), anyOrNull())
        verify(notificationService, never()).notify(any(), any(), any(), anyOrNull(), any(), any())
    }

    @Test
    fun `updateExpense rejects a caller who is not an active member before looking up the expense`() {
        val group = buildGroup()
        whenever(userService.getAuthenticatedUserId()).thenReturn(owner.id)
        whenever(groupService.isActiveMember(group.id, owner.id)).thenReturn(false)

        assertThrows<UnauthorizedException> { service.updateExpense(group.id, UUID.randomUUID(), editRequest()) }

        verify(groupService, never()).internalLockGroup(any())
        verify(expenseRepository, never()).findByIdAndGroupId(any(), any())
    }

    @Test
    fun `updateExpense rejects a member who neither added the expense nor is an admin`() {
        val group = buildGroup()
        val expense = buildExpense(group, createdBy = member1)
        whenever(userService.getAuthenticatedUserId()).thenReturn(owner.id)
        whenever(groupService.internalGetActiveMember(group.id, owner.id)).thenReturn(buildGroupMember(group, owner))
        whenever(groupService.internalLockGroup(group.id)).thenReturn(group)
        whenever(expenseRepository.findByIdAndGroupId(expense.id, group.id)).thenReturn(expense)

        assertThrows<UnauthorizedException> { service.updateExpense(group.id, expense.id, editRequest()) }

        assertThat(expense.title).isEqualTo("Dinner")
        verify(expenseRepository, never()).save(any())
        verify(expenseSplitRepository, never()).deleteAllByExpenseId(any())
    }

    private fun editRequest() =
        ExpenseRequest(
            title = "Lunch",
            amount = 100L,
            payers = listOf(ExpensePayerRequestDTO(owner.id)),
            expenseDate = LocalDate.now(),
            splitType = SplitType.EQUAL,
            splits = listOf(ExpenseSplitRequestDTO(owner.id)),
        )

    private fun buildExpense(
        group: Group,
        createdBy: User,
    ) = Expense(
        group = group,
        title = "Dinner",
        amount = 100L,
        splitType = SplitType.EQUAL,
        category = null,
        notes = null,
        createdBy = createdBy,
    )

    private fun buildGroup(
        id: UUID = UUID.randomUUID(),
        status: GroupStatus = GroupStatus.ACTIVE,
    ) = Group(
        name = "Test Group",
        currency = "USD",
        createdBy = owner,
        status = status,
        createdAt = Instant.now(),
        updatedAt = Instant.now(),
    )

    private fun buildGroupMember(
        group: Group,
        user: User,
    ) = GroupMember(
        group = group,
        user = user,
        role = MemberRole.MEMBER,
        status = MemberStatus.ACTIVE,
        joinedAt = Instant.now(),
    )

    private fun buildUser(email: String) =
        User(
            email = email,
            displayName = "User",
        )
}
