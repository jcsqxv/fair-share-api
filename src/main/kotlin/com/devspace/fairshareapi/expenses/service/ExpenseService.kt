package com.devspace.fairshareapi.expenses.service

import com.devspace.fairshareapi.audit.domain.AuditAction
import com.devspace.fairshareapi.audit.domain.AuditResourceType
import com.devspace.fairshareapi.audit.service.AuditLogService
import com.devspace.fairshareapi.currencies.service.ExchangeRateService
import com.devspace.fairshareapi.expenses.domain.Expense
import com.devspace.fairshareapi.expenses.domain.ExpenseSplit
import com.devspace.fairshareapi.expenses.domain.SplitType
import com.devspace.fairshareapi.expenses.dto.ExpenseDetailDTO
import com.devspace.fairshareapi.expenses.dto.ExpenseFilterRequest
import com.devspace.fairshareapi.expenses.dto.ExpenseRequest
import com.devspace.fairshareapi.expenses.dto.ExpenseSummaryDTO
import com.devspace.fairshareapi.expenses.dto.toDetailDTO
import com.devspace.fairshareapi.expenses.dto.toSummaryDTO
import com.devspace.fairshareapi.expenses.repository.ExpenseRateKey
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
import com.devspace.fairshareapi.shared.idempotency.IdempotencyScope
import com.devspace.fairshareapi.shared.idempotency.IdempotencyService
import com.devspace.fairshareapi.shared.idempotency.IdempotentResult
import com.devspace.fairshareapi.shared.storage.ImageUrls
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
    private val imageUrls: ImageUrls,
    private val idempotencyService: IdempotencyService,
) {
    /**
     * [createExpense] at most once per [idempotencyKey]: a repeat with the same key and request returns the
     * first result without saving again (FS-058). The key is claimed in this same transaction.
     */
    @Transactional
    fun createExpense(
        groupId: UUID,
        request: ExpenseRequest,
        idempotencyKey: UUID?,
    ): IdempotentResult<ExpenseDetailDTO> =
        idempotencyService.run(
            userId = userService.getAuthenticatedUserId(),
            key = idempotencyKey,
            scope = IdempotencyScope.EXPENSE_CREATE,
            request = mapOf("groupId" to groupId, "body" to request),
            resultType = ExpenseDetailDTO::class.java,
        ) { createExpense(groupId, request) }

    @Transactional
    fun createExpense(
        groupId: UUID,
        request: ExpenseRequest,
    ): ExpenseDetailDTO {
        val user = userService.getAuthenticatedUser()

        if (!groupService.isActiveMember(groupId, user.id)) {
            throw UnauthorizedException("You do not have access to this group.")
        }

        validateExpenseDate(request.expenseDate)

        // Fetch the rate before the lock, so a slow rate provider never holds up other changes to the group
        val groupCurrency = groupService.internalGetGroupCurrency(groupId)
        val conversion = resolveConversion(request, groupCurrency)

        // Lock before reading the members, so the checks below see any change that finished first
        val group = groupService.internalLockGroup(groupId)
        group.requireNotArchived()

        val activeMembers = groupService.internalGetActiveGroupMembers(groupId)
        val usersById = activeMembers.associate { it.user.id to it.user }

        validateExpenseRequest(request, usersById.keys)

        val payer = usersById.getValue(request.payerId)
        val participants = request.splits.map { usersById.getValue(it.userId) }

        val originalShares = originalShares(request)
        val converted = convert(request, originalShares, conversion, groupCurrency)

        val expense = saveExpense(group, payer, user, request, conversion, converted.total)
        val splits = saveSplits(expense, participants, originalShares, converted.shares)

        dispatchAuditLog(expense)
        dispatchNotifications(expense, activeMembers)

        return expense.toDetailDTO(splits, imageUrls.presigned(expense.receiptKey))
    }

    /**
     * Replaces the whole expense. If the money is unchanged (payer, amounts, currency, rate, date, split
     * type and shares), the shares are kept and only the descriptive fields change.
     */
    @Transactional
    fun updateExpense(
        groupId: UUID,
        expenseId: UUID,
        request: ExpenseRequest,
    ): ExpenseDetailDTO {
        val userId = userService.getAuthenticatedUserId()

        if (!groupService.isActiveMember(groupId, userId)) {
            throw UnauthorizedException("You do not have access to this group.")
        }

        validateExpenseDate(request.expenseDate)

        // Fetch a new rate before the lock, and only if the currency or date changes
        val groupCurrency = groupService.internalGetGroupCurrency(groupId)
        val requestCurrency = requestCurrency(request, groupCurrency)
        val storedRateKey = expenseRepository.findRateKey(expenseId, groupId)
        val fetched =
            if (storedRateKey?.matches(requestCurrency, request.expenseDate) == true) {
                null
            } else {
                resolveConversion(request, groupCurrency)
            }

        val group = groupService.internalLockGroup(groupId)

        val caller =
            groupService.internalGetActiveMember(groupId, userId)
                ?: throw UnauthorizedException("You do not have access to this group.")

        val expense =
            expenseRepository.findByIdAndGroupId(expenseId, groupId)
                ?: throw ExpenseNotFoundException(expenseId)

        if (expense.createdBy.id != userId && caller.role != MemberRole.ADMIN) {
            throw UnauthorizedException("Only the person who added this expense or an admin can edit it.")
        }

        group.requireNotArchived()

        // Another edit may have changed the currency or date while this one waited for the lock
        val conversion =
            fetched
                ?: if (ExpenseRateKey(expense.originalCurrency, expense.expenseDate).matches(requestCurrency, request.expenseDate)) {
                    Conversion(expense.originalCurrency, expense.exchangeRate, expense.rateDate)
                } else {
                    resolveConversion(request, groupCurrency)
                }

        val oldSplits = expenseSplitRepository.findAllWithUserByExpenseId(expenseId)
        val activeMembers = groupService.internalGetActiveGroupMembers(groupId)
        val activeUserIds = activeMembers.map { it.user.id }.toSet()

        // People already on the expense may stay on it after leaving, as long as their balance doesn't change
        val usersById =
            (oldSplits.map { it.user } + expense.payer + activeMembers.map { it.user }).associateBy { it.id }
        val allowedIds = activeUserIds + oldSplits.map { it.user.id } + expense.payer.id
        validateExpenseRequest(request, allowedIds)

        val payer = usersById.getValue(request.payerId)
        val participants = request.splits.map { usersById.getValue(it.userId) }

        val originalShares = originalShares(request)
        val converted = convert(request, originalShares, conversion, groupCurrency)

        val before = netPositions(expense.payer.id, expense.amount, oldSplits.map { it.user.id to it.amount })
        val after = netPositions(payer.id, converted.total, participants.map { it.id }.zip(converted.shares))
        requireNoFormerMemberAffected(before, after, activeUserIds, usersById, "edited")

        val beforeState = expense.auditSnapshot(oldSplits)
        val moneyUnchanged =
            expense.payer.id == payer.id &&
                expense.amount == converted.total &&
                expense.originalAmount == request.amount &&
                expense.originalCurrency == conversion.currency &&
                expense.exchangeRate.compareTo(conversion.rate) == 0 &&
                expense.rateDate == conversion.rateDate &&
                expense.expenseDate == request.expenseDate &&
                expense.splitType == request.splitType &&
                oldSplits.associate { it.user.id to (it.originalAmount to it.amount) } ==
                participants.indices.associate { participants[it].id to (originalShares[it] to converted.shares[it]) }

        expense.title = request.title.trim()
        expense.category = request.category?.trim()
        expense.notes = request.notes?.trim()
        expense.payer = payer
        expense.amount = converted.total
        expense.splitType = request.splitType
        expense.expenseDate = request.expenseDate
        expense.originalCurrency = conversion.currency
        expense.originalAmount = request.amount
        expense.exchangeRate = conversion.rate
        expense.rateDate = conversion.rateDate
        expenseRepository.save(expense)

        val splits =
            if (moneyUnchanged) {
                oldSplits
            } else {
                expenseSplitRepository.deleteAllByExpenseId(expenseId)
                saveSplits(expense, participants, originalShares, converted.shares)
            }

        auditLogService.log(
            groupId = groupId,
            action = AuditAction.EXPENSE_UPDATED,
            resourceType = AuditResourceType.EXPENSE,
            resourceId = expense.id,
            beforeState = beforeState,
            afterState = expense.auditSnapshot(splits),
        )

        val involved = oldSplits.map { it.user.id } + expense.payer.id + before.keys + after.keys
        val recipients = involved.toSet().filter { it in activeUserIds && it != userId }
        if (recipients.isNotEmpty()) {
            notificationService.sendBulkNotifications(
                userIds = recipients,
                type = NotificationType.EXPENSE_EDITED,
                resourceId = expense.id,
                resourceType = ResourceType.EXPENSE,
                inApp = true,
                email = true,
            )
        }

        return expense.toDetailDTO(splits, imageUrls.presigned(expense.receiptKey))
    }

    private fun Expense.auditSnapshot(splits: List<ExpenseSplit>): Map<String, Any?> =
        mapOf(
            "title" to title,
            "payerId" to payer.id,
            "groupAmount" to amount,
            "originalAmount" to originalAmount,
            "originalCurrency" to originalCurrency,
            "exchangeRate" to exchangeRate,
            "rateDate" to rateDate,
            "expenseDate" to expenseDate,
            "splitType" to splitType,
            "splits" to
                splits.map {
                    mapOf("userId" to it.user.id, "originalAmount" to it.originalAmount, "groupAmount" to it.amount)
                },
        )

    private fun requestCurrency(
        request: ExpenseRequest,
        groupCurrency: String,
    ): String = request.currency?.uppercase() ?: groupCurrency

    private fun validateExpenseDate(expenseDate: LocalDate) {
        val today = LocalDate.now(ZoneOffset.UTC)
        if (expenseDate.isAfter(today.plusDays(1))) {
            throw BusinessRuleException("Expense date cannot be more than 1 day in the future.")
        }
        if (expenseDate.isBefore(today.minusYears(MAX_EXPENSE_AGE_YEARS))) {
            throw BusinessRuleException("Expense date cannot be more than $MAX_EXPENSE_AGE_YEARS years in the past.")
        }
    }

    private fun convert(
        request: ExpenseRequest,
        originalShares: List<Long>,
        conversion: Conversion,
        groupCurrency: String,
    ): ShareConversion.Converted {
        val converted =
            ShareConversion.convert(request.amount, originalShares, conversion.rate, conversion.currency, groupCurrency)
        if (converted.total > ExpenseRequest.MAX_AMOUNT) {
            throw BusinessRuleException("The amount is too large once converted to $groupCurrency.")
        }
        return converted
    }

    /** The currency the expense was entered in, and the market rate that converts it into the group's. */
    private data class Conversion(
        val currency: String,
        val rate: BigDecimal,
        val rateDate: LocalDate,
    )

    private fun resolveConversion(
        request: ExpenseRequest,
        groupCurrency: String,
    ): Conversion {
        val currency = requestCurrency(request, groupCurrency)
        if (currency.equals(groupCurrency, ignoreCase = true)) {
            return Conversion(groupCurrency, BigDecimal.ONE, request.expenseDate)
        }

        exchangeRateService.validateCurrencyCode(currency)

        // The rate on the day the money was spent; the provider has none for the future
        val day = minOf(request.expenseDate, LocalDate.now(ZoneOffset.UTC))
        val rate = exchangeRateService.getRateOn(currency, groupCurrency, day)
        return Conversion(currency, rate.rate, rate.date ?: day)
    }

    /** [allowedIds]: active members, plus on an edit the people already on the expense. */
    private fun validateExpenseRequest(
        request: ExpenseRequest,
        allowedIds: Set<UUID>,
    ) {
        if (!allowedIds.contains(request.payerId)) {
            throw BusinessRuleException("Payer must be an active member of the group.")
        }

        if (request.splits.isEmpty()) {
            throw BusinessRuleException("At least one participant is required.")
        }

        if (request.splits
                .map { it.userId }
                .toSet()
                .size != request.splits.size
        ) {
            throw BusinessRuleException("A participant is listed more than once.")
        }

        request.splits.forEach {
            if (!allowedIds.contains(it.userId)) {
                throw BusinessRuleException("Participant '${it.userId}' is not an active member of the group.")
            }
        }
    }

    /** Each participant's share in the currency the expense was entered in, in request order. */
    private fun originalShares(request: ExpenseRequest): List<Long> =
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
        request: ExpenseRequest,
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
        participants: List<User>,
        originalShares: List<Long>,
        groupShares: List<Long>,
    ): List<ExpenseSplit> {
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

        return expense.toDetailDTO(
            expenseSplitRepository.findAllWithUserByExpenseId(expenseId),
            imageUrls.presigned(expense.receiptKey),
        )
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
        val usersById = (splits.map { it.user } + expense.payer).associateBy { it.id }
        val before = netPositions(expense.payer.id, expense.amount, splits.map { it.user.id to it.amount })
        requireNoFormerMemberAffected(before, emptyMap(), activeUserIds, usersById, "deleted")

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

    /** What each person paid minus their share: their contribution to the group's balances. */
    private fun netPositions(
        payerId: UUID,
        total: Long,
        shares: List<Pair<UUID, Long>>,
    ): Map<UUID, Long> {
        val positions = mutableMapOf(payerId to total)
        shares.forEach { (userId, share) -> positions.merge(userId, -share, Long::plus) }
        return positions
    }

    /**
     * Someone who has left or been removed went with a zero balance and can no longer settle, so a delete
     * or edit must not change what they paid minus what they owe.
     */
    private fun requireNoFormerMemberAffected(
        before: Map<UUID, Long>,
        after: Map<UUID, Long>,
        activeUserIds: Set<UUID>,
        usersById: Map<UUID, User>,
        action: String,
    ) {
        val affected =
            (before.keys + after.keys).filter { userId ->
                userId !in activeUserIds && (after[userId] ?: 0L) != (before[userId] ?: 0L)
            }
        if (affected.isEmpty()) return

        val names = affected.map { usersById[it]?.displayName ?: it.toString() }
        throw BusinessRuleException(
            "This expense can't be $action because it would change the balance of " +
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
                expense.toSummaryDTO(splitMap[expense.id], imageUrls.presigned(expense.receiptKey))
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
            "deletedAt" to "deleted_at",
        )

    private companion object {
        const val MAX_EXPENSE_AGE_YEARS = 5L
    }
}
