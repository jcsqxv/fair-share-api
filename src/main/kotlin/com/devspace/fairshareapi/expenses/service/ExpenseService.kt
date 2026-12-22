package com.devspace.fairshareapi.expenses.service

import com.devspace.fairshareapi.audit.domain.AuditAction
import com.devspace.fairshareapi.audit.domain.AuditResourceType
import com.devspace.fairshareapi.audit.service.AuditLogService
import com.devspace.fairshareapi.currencies.service.ExchangeRateService
import com.devspace.fairshareapi.expenses.domain.Expense
import com.devspace.fairshareapi.expenses.domain.ExpenseSplit
import com.devspace.fairshareapi.expenses.domain.SplitType
import com.devspace.fairshareapi.expenses.dto.CreateExpenseRequest
import com.devspace.fairshareapi.expenses.dto.ExpenseDetailDTO
import com.devspace.fairshareapi.expenses.dto.ExpenseFilterRequest
import com.devspace.fairshareapi.expenses.dto.ExpenseSummaryDTO
import com.devspace.fairshareapi.expenses.dto.toDetailDTO
import com.devspace.fairshareapi.expenses.dto.toSummaryDTO
import com.devspace.fairshareapi.expenses.repository.ExpenseRepository
import com.devspace.fairshareapi.expenses.repository.ExpenseSplitRepository
import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.groups.domain.GroupMember
import com.devspace.fairshareapi.groups.domain.MemberRole
import com.devspace.fairshareapi.groups.service.GroupService
import com.devspace.fairshareapi.notifications.domain.NotificationType
import com.devspace.fairshareapi.notifications.domain.ResourceType
import com.devspace.fairshareapi.notifications.service.NotificationService
import com.devspace.fairshareapi.shared.PageableSanitizer
import com.devspace.fairshareapi.shared.exception.BusinessRuleException
import com.devspace.fairshareapi.shared.exception.ExpenseNotFoundException
import com.devspace.fairshareapi.shared.exception.SplitAmountMismatchException
import com.devspace.fairshareapi.shared.exception.UnauthorizedException
import com.devspace.fairshareapi.users.domain.User
import com.devspace.fairshareapi.users.service.UserService
import org.springframework.data.domain.Page
import org.springframework.data.domain.PageImpl
import org.springframework.data.domain.Pageable
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

@Service
class ExpenseService(
    private val expenseRepository: ExpenseRepository,
    private val expenseSplitRepository: ExpenseSplitRepository,
    private val groupService: GroupService,
    private val userService: UserService,
    private val auditLogService: AuditLogService,
    private val notificationService: NotificationService,
    private val exchangeRateService: ExchangeRateService,
) {
    @Transactional
    fun createExpense(
        groupId: UUID,
        request: CreateExpenseRequest,
    ): ExpenseDetailDTO {
        val user = userService.getAuthenticatedUser()

        if (!groupService.isActiveMember(groupId, user.id)) {
            throw UnauthorizedException("You do not have access to this group.")
        }

        if (request.expenseDate.isAfter(LocalDate.now().plusDays(1))) {
            throw BusinessRuleException("Expense date cannot be more than 1 day in the future.")
        }

        // Fetch the rate before the lock, so a slow rate provider never holds up other changes to the group
        val groupCurrency = groupService.internalGetGroupCurrency(groupId)
        val conversion = resolveConversion(request, groupCurrency)

        // Lock before reading the members, so the checks below see any change that finished first
        val group = groupService.internalLockGroup(groupId)
        group.requireNotArchived()

        val activeMembers = groupService.internalGetActiveGroupMembers(groupId)

        validateExpenseRequest(request, activeMembers)

        val payer = activeMembers.first { it.user.id == request.payerId }.user

        val originalShares = originalShares(request)
        val converted =
            ShareConversion.convert(request.amount, originalShares, conversion.rate, conversion.currency, groupCurrency)

        val expense = saveExpense(group, payer, user, request, conversion, converted.total)
        val splits = saveSplits(expense, request, activeMembers, originalShares, converted.shares)

        dispatchAuditLog(expense)
        dispatchNotifications(expense, activeMembers)

        return expense.toDetailDTO(splits)
    }

    /** The currency the expense was entered in, and the market rate that converts it into the group's. */
    private data class Conversion(
        val currency: String,
        val rate: BigDecimal,
        val rateDate: LocalDate,
    )

    private fun resolveConversion(
        request: CreateExpenseRequest,
        groupCurrency: String,
    ): Conversion {
        val currency = request.currency?.uppercase() ?: groupCurrency
        if (currency.equals(groupCurrency, ignoreCase = true)) {
            return Conversion(groupCurrency, BigDecimal.ONE, request.expenseDate)
        }

        exchangeRateService.validateCurrencyCode(currency)

        // The rate on the day the money was spent; the provider has none for the future
        val day = minOf(request.expenseDate, LocalDate.now(ZoneOffset.UTC))
        val rate = exchangeRateService.getRateOn(currency, groupCurrency, day)
        return Conversion(currency, rate.rate, rate.date ?: day)
    }

    private fun validateExpenseRequest(
        request: CreateExpenseRequest,
        activeMembers: List<GroupMember>,
    ) {
        val activeMemberIds = activeMembers.map { it.user.id }.toSet()

        if (!activeMemberIds.contains(request.payerId)) {
            throw BusinessRuleException("Payer must be an active member of the group.")
        }

        if (request.splits.isEmpty()) {
            throw BusinessRuleException("At least one participant is required.")
        }

        request.splits.forEach {
            if (!activeMemberIds.contains(it.userId)) {
                throw BusinessRuleException("Participant '${it.userId}' is not an active member of the group.")
            }
        }
    }

    /** Each participant's share in the currency the expense was entered in, in request order. */
    private fun originalShares(request: CreateExpenseRequest): List<Long> =
        when (request.splitType) {
            SplitType.EQUAL -> {
                val count = request.splits.size
                if (request.amount < count) {
                    throw BusinessRuleException("Amount is too small to split equally between $count participants.")
                }
                val base = request.amount / count
                val remainder = (request.amount % count).toInt()
                List(count) { index -> if (index < remainder) base + 1 else base }
            }

            SplitType.EXACT -> {
                val shares =
                    request.splits.map {
                        val amount = it.amount ?: throw BusinessRuleException("Amount is required for exact splits.")
                        if (amount < 1) {
                            throw BusinessRuleException("Split amount must be greater than 0.")
                        }
                        amount
                    }
                val sum = shares.sum()
                if (sum != request.amount) {
                    throw SplitAmountMismatchException(
                        "Exact split amounts must sum to the total expense amount. Expected ${request.amount}, but got $sum.",
                    )
                }
                shares
            }
        }

    private fun saveExpense(
        group: Group,
        payer: User,
        createdBy: User,
        request: CreateExpenseRequest,
        conversion: Conversion,
        groupAmount: Long,
    ): Expense {
        val expense =
            Expense(
                group = group,
                payer = payer,
                title = request.title.trim(),
                amount = groupAmount,
                splitType = request.splitType,
                category = request.category?.trim(),
                expenseDate = request.expenseDate,
                notes = request.notes?.trim(),
                receiptUrl = request.receiptUrl?.trim(),
                createdBy = createdBy,
                deletedAt = null,
                originalCurrency = conversion.currency,
                originalAmount = request.amount,
                exchangeRate = conversion.rate,
                rateDate = conversion.rateDate,
            )
        return expenseRepository.save(expense)
    }

    private fun saveSplits(
        expense: Expense,
        request: CreateExpenseRequest,
        activeMembers: List<GroupMember>,
        originalShares: List<Long>,
        groupShares: List<Long>,
    ): List<ExpenseSplit> {
        val membersById = activeMembers.associateBy { it.user.id }
        val participants = request.splits.map { membersById.getValue(it.userId).user }
        val ownCurrencyRates = resolveOwnCurrencyRates(expense, participants)

        val splits =
            participants.mapIndexed { index, participant ->
                ExpenseSplit(
                    expense = expense,
                    user = participant,
                    amount = groupShares[index],
                    targetCurrency = participant.defaultCurrency,
                    exchangeRate = ownCurrencyRates[participant.defaultCurrency] ?: BigDecimal.ONE,
                    originalAmount = originalShares[index],
                )
            }
        return expenseSplitRepository.saveAll(splits)
    }

    /** Factors from the group's currency to each participant's own, at the expense date's rate. */
    private fun resolveOwnCurrencyRates(
        expense: Expense,
        participants: List<User>,
    ): Map<String, BigDecimal> =
        participants.map { it.defaultCurrency }.toSet().associateWith { targetCurrency ->
            exchangeRateService.getMinorUnitMultiplier(expense.group.currency, targetCurrency, expense.expenseDate)
        }

    private fun dispatchAuditLog(expense: Expense) {
        auditLogService.log(
            groupId = expense.group.id,
            action = AuditAction.EXPENSE_CREATED,
            resourceType = AuditResourceType.EXPENSE,
            resourceId = expense.id,
            beforeState = null,
            afterState = mapOf("amount" to expense.amount, "title" to expense.title),
        )
    }

    private fun dispatchNotifications(
        expense: Expense,
        activeMembers: List<GroupMember>,
    ) {
        val userIds = activeMembers.map { it.user.id }
        notificationService.sendBulkNotifications(
            userIds = userIds,
            type = NotificationType.EXPENSE_ADDED,
            resourceId = expense.id,
            resourceType = ResourceType.EXPENSE,
            inApp = true,
            email = true,
        )
    }

    @Transactional(readOnly = true)
    fun getExpense(
        groupId: UUID,
        expenseId: UUID,
    ): ExpenseDetailDTO {
        val userId = userService.getAuthenticatedUserId()

        if (!groupService.isActiveMember(groupId, userId)) {
            throw UnauthorizedException("You do not have access to view this group.")
        }

        val expense =
            expenseRepository.findByIdAndGroupIdIncludingDeleted(expenseId, groupId)
                ?: throw ExpenseNotFoundException(expenseId)

        return expense.toDetailDTO(expenseSplitRepository.findAllWithUserByExpenseId(expenseId))
    }

    @Transactional
    fun deleteExpense(
        groupId: UUID,
        expenseId: UUID,
    ) {
        val userId = userService.getAuthenticatedUserId()

        if (!groupService.isActiveMember(groupId, userId)) {
            throw UnauthorizedException("You do not have access to this group.")
        }

        // Lock before reading anything below, so a second delete waits and then finds the expense gone
        val group = groupService.internalLockGroup(groupId)

        val caller =
            groupService.internalGetActiveMember(groupId, userId)
                ?: throw UnauthorizedException("You do not have access to this group.")

        val expense =
            expenseRepository.findByIdAndGroupId(expenseId, groupId)
                ?: throw ExpenseNotFoundException(expenseId)

        if (expense.createdBy.id != userId && caller.role != MemberRole.ADMIN) {
            throw UnauthorizedException("Only the person who added this expense or an admin can delete it.")
        }

        group.requireNotArchived()

        val splits = expenseSplitRepository.findAllWithUserByExpenseId(expenseId)
        val activeMembers = groupService.internalGetActiveGroupMembers(groupId)
        val activeUserIds = activeMembers.map { it.user.id }.toSet()
        requireNoFormerMemberAffected(expense, splits, activeUserIds)

        expense.deletedAt = Instant.now()
        expenseRepository.save(expense)

        auditLogService.log(
            groupId = groupId,
            action = AuditAction.EXPENSE_DELETED,
            resourceType = AuditResourceType.EXPENSE,
            resourceId = expense.id,
            beforeState = mapOf("amount" to expense.amount, "title" to expense.title),
            afterState = mapOf("deletedAt" to expense.deletedAt.toString()),
        )

        val recipients = (splits.map { it.user.id } + expense.payer.id).toSet().filter { it in activeUserIds && it != userId }
        if (recipients.isNotEmpty()) {
            notificationService.sendBulkNotifications(
                userIds = recipients,
                type = NotificationType.EXPENSE_DELETED,
                resourceId = expense.id,
                resourceType = ResourceType.EXPENSE,
                inApp = true,
                email = true,
            )
        }
    }

    /**
     * Deleting an expense takes back what the payer paid and each share. Someone who has left or been
     * removed went with a zero balance and can no longer settle, so their balance must not change.
     */
    private fun requireNoFormerMemberAffected(
        expense: Expense,
        splits: List<ExpenseSplit>,
        activeUserIds: Set<UUID>,
    ) {
        val change = mutableMapOf<UUID, Long>()
        change.merge(expense.payer.id, -expense.amount, Long::plus)
        splits.forEach { change.merge(it.user.id, it.amount, Long::plus) }

        val affected = change.filter { (userId, amount) -> amount != 0L && userId !in activeUserIds }.keys
        if (affected.isEmpty()) return

        val names =
            affected.map { id -> splits.firstOrNull { it.user.id == id }?.user?.displayName ?: expense.payer.displayName }
        throw BusinessRuleException(
            "This expense can't be deleted because it would change the balance of " +
                "${names.sorted().joinToString(", ")}, who is no longer in the group.",
        )
    }

    @Transactional(readOnly = true)
    fun getExpenses(
        groupId: UUID,
        filter: ExpenseFilterRequest,
        pageable: Pageable,
    ): Page<ExpenseSummaryDTO> {
        val userId = userService.getAuthenticatedUserId()

        if (!groupService.isActiveMember(groupId, userId)) {
            throw UnauthorizedException("You do not have access to view this group.")
        }

        val sanitizedPageable =
            PageableSanitizer.sanitize(
                pageable,
                allowedSorts = expenseSortColumns,
            )

        val expensesPage =
            expenseRepository.findExpenses(
                groupId = groupId,
                category = filter.category?.ifBlank { null },
                payerId = filter.payerId,
                fromDate = filter.fromDate,
                toDate = filter.toDate,
                includeDeleted = filter.includeDeleted,
                pageable = sanitizedPageable,
            )

        if (expensesPage.isEmpty) {
            return PageImpl(emptyList(), sanitizedPageable, expensesPage.totalElements)
        }

        val expenseIds = expensesPage.content.map { it.id }
        val splits = expenseSplitRepository.findByExpenseIdInAndUserIdIncludingDeleted(expenseIds, userId)
        val splitMap = splits.associateBy { it.expense.id }

        val dtos =
            expensesPage.content.map { expense ->
                expense.toSummaryDTO(splitMap[expense.id])
            }

        return PageImpl(dtos, sanitizedPageable, expensesPage.totalElements)
    }

    // Every field the expenses list can be sorted by. Anything else is a 400.
    private val expenseSortColumns =
        mapOf(
            "id" to "id",
            "title" to "title",
            "amount" to "amount",
            "groupAmount" to "amount",
            "category" to "category",
            "notes" to "notes",
            "createdBy" to "created_by",
            "expenseDate" to "expense_date",
            "createdAt" to "created_at",
            "updatedAt" to "updated_at",
            "splitType" to "split_type",
            "payerId" to "payer_id",
            "groupId" to "group_id",
            "receiptUrl" to "receipt_url",
            "deletedAt" to "deleted_at",
        )
}
