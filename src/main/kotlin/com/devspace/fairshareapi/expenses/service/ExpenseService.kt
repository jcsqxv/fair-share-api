package com.devspace.fairshareapi.expenses.service

import com.devspace.fairshareapi.audit.domain.AuditAction
import com.devspace.fairshareapi.audit.domain.AuditResourceType
import com.devspace.fairshareapi.audit.service.AuditLogService
import com.devspace.fairshareapi.currencies.service.ExchangeRateService
import com.devspace.fairshareapi.expenses.domain.Expense
import com.devspace.fairshareapi.expenses.domain.ExpensePayer
import com.devspace.fairshareapi.expenses.domain.ExpenseSplit
import com.devspace.fairshareapi.expenses.domain.SplitType
import com.devspace.fairshareapi.expenses.dto.ExpenseDetailDTO
import com.devspace.fairshareapi.expenses.dto.ExpenseFilterRequest
import com.devspace.fairshareapi.expenses.dto.ExpenseRequest
import com.devspace.fairshareapi.expenses.dto.ExpenseSummaryDTO
import com.devspace.fairshareapi.expenses.dto.toDetailDTO
import com.devspace.fairshareapi.expenses.dto.toSummaryDTO
import com.devspace.fairshareapi.expenses.repository.ExpensePayerRepository
import com.devspace.fairshareapi.expenses.repository.ExpenseRateKey
import com.devspace.fairshareapi.expenses.repository.ExpenseRepository
import com.devspace.fairshareapi.expenses.repository.ExpenseSplitRepository
import com.devspace.fairshareapi.groups.domain.Group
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
import com.devspace.fairshareapi.shared.storage.ImageUploads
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
    private val expensePayerRepository: ExpensePayerRepository,
    private val groupService: GroupService,
    private val userService: UserService,
    private val auditLogService: AuditLogService,
    private val notificationService: NotificationService,
    private val exchangeRateService: ExchangeRateService,
    private val imageUrls: ImageUrls,
    private val imageUploads: ImageUploads,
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

        val participants = request.splits.map { usersById.getValue(it.userId) }
        val originalShares = originalShares(request)
        val originalPaid = originalPayments(request, originalShares)
        val payers = originalPaid.map { usersById.getValue(it.first) }
        val converted = convert(request, originalPaid.map { it.second }, originalShares, conversion, groupCurrency)

        val expense = saveExpense(group, user, request, conversion, converted.total)
        val savedPayers = savePayers(expense, payers, originalPaid.map { it.second }, converted.paid)
        val splits = saveSplits(expense, participants, originalShares, converted.shares)

        dispatchAuditLog(expense, savedPayers)
        dispatchNotifications(expense, (payers + participants).map { it.id }, user.id)

        return expense.toDetailDTO(savedPayers, splits, imageUrls)
    }

    /**
     * Replaces the whole expense. If the money is unchanged (payers, amounts, currency, rate, date, split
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
        val oldPayers = expensePayerRepository.findAllWithUserByExpenseId(expenseId)
        val activeMembers = groupService.internalGetActiveGroupMembers(groupId)
        val activeUserIds = activeMembers.map { it.user.id }.toSet()

        // People already on the expense may stay on it after leaving, as long as their balance doesn't change
        val usersById =
            (oldSplits.map { it.user } + oldPayers.map { it.user } + activeMembers.map { it.user }).associateBy { it.id }
        val allowedIds = activeUserIds + oldSplits.map { it.user.id } + oldPayers.map { it.user.id }
        validateExpenseRequest(request, allowedIds)

        val participants = request.splits.map { usersById.getValue(it.userId) }
        val originalShares = originalShares(request)
        val originalPaid = originalPayments(request, originalShares)
        val payers = originalPaid.map { usersById.getValue(it.first) }
        val converted = convert(request, originalPaid.map { it.second }, originalShares, conversion, groupCurrency)

        val before = netPositions(oldPayers.map { it.user.id to it.amount }, oldSplits.map { it.user.id to it.amount })
        val after = netPositions(payers.map { it.id }.zip(converted.paid), participants.map { it.id }.zip(converted.shares))
        requireNoFormerMemberAffected(before, after, activeUserIds, usersById, "edited")

        val beforeState = expense.auditSnapshot(oldPayers, oldSplits)
        val moneyUnchanged =
            expense.amount == converted.total &&
                expense.originalAmount == request.amount &&
                expense.originalCurrency == conversion.currency &&
                expense.exchangeRate.compareTo(conversion.rate) == 0 &&
                expense.rateDate == conversion.rateDate &&
                expense.expenseDate == request.expenseDate &&
                expense.splitType == request.splitType &&
                oldPayers.associate { it.user.id to (it.originalAmount to it.amount) } ==
                payers.indices.associate { payers[it].id to (originalPaid[it].second to converted.paid[it]) } &&
                oldSplits.associate { it.user.id to (it.originalAmount to it.amount) } ==
                participants.indices.associate { participants[it].id to (originalShares[it] to converted.shares[it]) }

        expense.title = request.title.trim()
        expense.category = request.category?.trim()
        expense.notes = request.notes?.trim()
        expense.amount = converted.total
        expense.splitType = request.splitType
        expense.expenseDate = request.expenseDate
        expense.originalCurrency = conversion.currency
        expense.originalAmount = request.amount
        expense.exchangeRate = conversion.rate
        expense.rateDate = conversion.rateDate
        expenseRepository.save(expense)

        val (savedPayers, splits) =
            if (moneyUnchanged) {
                oldPayers to oldSplits
            } else {
                expensePayerRepository.deleteAllByExpenseId(expenseId)
                expenseSplitRepository.deleteAllByExpenseId(expenseId)
                // A payer who stays keeps their proof of payment; a removed payer's file goes once this commits
                val proofs = oldPayers.associate { it.user.id to it.proofKey }
                val removedProofs = oldPayers.filter { old -> payers.none { it.id == old.user.id } }.mapNotNull { it.proofKey }
                imageUploads.deleteAfterCommit(removedProofs)
                savePayers(expense, payers, originalPaid.map { it.second }, converted.paid, proofs) to
                    saveSplits(expense, participants, originalShares, converted.shares)
            }

        auditLogService.log(
            groupId = groupId,
            action = AuditAction.EXPENSE_UPDATED,
            resourceType = AuditResourceType.EXPENSE,
            resourceId = expense.id,
            beforeState = beforeState,
            afterState = expense.auditSnapshot(savedPayers, splits),
        )

        val recipients = (before.keys + after.keys).filter { it in activeUserIds && it != userId }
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

        return expense.toDetailDTO(savedPayers, splits, imageUrls)
    }

    private fun Expense.auditSnapshot(
        payers: List<ExpensePayer>,
        splits: List<ExpenseSplit>,
    ): Map<String, Any?> =
        mapOf(
            "title" to title,
            "payers" to payers.auditSnapshot(),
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

    private fun List<ExpensePayer>.auditSnapshot() =
        map { mapOf("userId" to it.user.id, "originalAmount" to it.originalAmount, "groupAmount" to it.amount) }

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

    /** The total, what each payer paid and each share, in the group's currency. */
    private data class ConvertedMoney(
        val total: Long,
        val paid: List<Long>,
        val shares: List<Long>,
    )

    // Payments and shares are converted from the same total with the same rounding, so each adds up to it exactly
    private fun convert(
        request: ExpenseRequest,
        originalPaid: List<Long>,
        originalShares: List<Long>,
        conversion: Conversion,
        groupCurrency: String,
    ): ConvertedMoney {
        val shares =
            ShareConversion.convert(request.amount, originalShares, conversion.rate, conversion.currency, groupCurrency)
        if (shares.total > ExpenseRequest.MAX_AMOUNT) {
            throw BusinessRuleException("The amount is too large once converted to $groupCurrency.")
        }
        val paid =
            ShareConversion.convert(request.amount, originalPaid, conversion.rate, conversion.currency, groupCurrency, part = "payment")
        return ConvertedMoney(shares.total, paid.shares, shares.shares)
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
        val payers = request.payers
        when {
            request.eachPaidOwnShare && payers != null -> {
                throw BusinessRuleException("Send either payers or eachPaidOwnShare, not both.")
            }

            !request.eachPaidOwnShare && payers == null -> {
                throw BusinessRuleException("Say who paid: list the payers, or set eachPaidOwnShare if everyone paid their own share.")
            }

            payers != null && payers.isEmpty() -> {
                throw BusinessRuleException("At least one payer is required.")
            }
        }
        payers?.let { list ->
            if (list.map { it.userId }.toSet().size != list.size) {
                throw BusinessRuleException("A payer is listed more than once.")
            }
            list.forEach {
                if (!allowedIds.contains(it.userId)) {
                    throw BusinessRuleException("Payer '${it.userId}' is not an active member of the group.")
                }
            }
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

    /** What each payer paid in the currency the expense was entered in, in request order. */
    private fun originalPayments(
        request: ExpenseRequest,
        originalShares: List<Long>,
    ): List<Pair<UUID, Long>> {
        if (request.eachPaidOwnShare) {
            return request.splits.map { it.userId }.zip(originalShares)
        }
        val payers = requireNotNull(request.payers)
        if (payers.size == 1) {
            val amount = payers.single().amount
            if (amount != null && amount != request.amount) {
                throw BusinessRuleException("The payer's amount must equal the expense amount when one person paid.")
            }
            return listOf(payers.single().userId to request.amount)
        }
        val amounts =
            payers.map {
                it.amount ?: throw BusinessRuleException("An amount is required for each payer when several people paid.")
            }
        val sum = amounts.sum()
        if (sum != request.amount) {
            throw BusinessRuleException(
                "Payer amounts must add up to the expense amount. Expected ${request.amount}, but got $sum.",
            )
        }
        return payers.map { it.userId }.zip(amounts)
    }

    private fun saveExpense(
        group: Group,
        createdBy: User,
        request: ExpenseRequest,
        conversion: Conversion,
        groupAmount: Long,
    ): Expense {
        val expense =
            Expense(
                group = group,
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

    private fun savePayers(
        expense: Expense,
        payers: List<User>,
        originalPaid: List<Long>,
        groupPaid: List<Long>,
        proofs: Map<UUID, String?> = emptyMap(),
    ): List<ExpensePayer> =
        expensePayerRepository.saveAll(
            payers.mapIndexed { index, payer ->
                ExpensePayer(
                    expense = expense,
                    user = payer,
                    amount = groupPaid[index],
                    originalAmount = originalPaid[index],
                    proofKey = proofs[payer.id],
                )
            },
        )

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

    private fun dispatchAuditLog(
        expense: Expense,
        payers: List<ExpensePayer>,
    ) {
        auditLogService.log(
            groupId = expense.group.id,
            action = AuditAction.EXPENSE_CREATED,
            resourceType = AuditResourceType.EXPENSE,
            resourceId = expense.id,
            beforeState = null,
            afterState = mapOf("amount" to expense.amount, "title" to expense.title, "payers" to payers.auditSnapshot()),
        )
    }

    /** Everyone who paid or shares the expense, except whoever added it (FS-065); all are active members. */
    private fun dispatchNotifications(
        expense: Expense,
        involved: List<UUID>,
        creatorId: UUID,
    ) {
        val recipients = involved.toSet() - creatorId
        if (recipients.isEmpty()) return
        notificationService.sendBulkNotifications(
            userIds = recipients.toList(),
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
            expensePayerRepository.findAllWithUserByExpenseId(expenseId),
            expenseSplitRepository.findAllWithUserByExpenseId(expenseId),
            imageUrls,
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
        val payers = expensePayerRepository.findAllWithUserByExpenseId(expenseId)
        val activeMembers = groupService.internalGetActiveGroupMembers(groupId)
        val activeUserIds = activeMembers.map { it.user.id }.toSet()
        val usersById = (splits.map { it.user } + payers.map { it.user }).associateBy { it.id }
        val before = netPositions(payers.map { it.user.id to it.amount }, splits.map { it.user.id to it.amount })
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

        val recipients = before.keys.filter { it in activeUserIds && it != userId }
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
        paid: List<Pair<UUID, Long>>,
        shares: List<Pair<UUID, Long>>,
    ): Map<UUID, Long> {
        val positions = mutableMapOf<UUID, Long>()
        paid.forEach { (userId, amount) -> positions.merge(userId, amount, Long::plus) }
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
        val payersByExpense = expensePayerRepository.findAllWithUserByExpenseIdIn(expenseIds).groupBy { it.expense.id }

        val dtos =
            expensesPage.content.map { expense ->
                expense.toSummaryDTO(payersByExpense[expense.id].orEmpty(), splitMap[expense.id], imageUrls)
            }

        return PageImpl(dtos, sanitizedPageable, expensesPage.totalElements)
    }

    // Every field the expenses list can be sorted by. Anything else is a 400; payerId has no single
    // value once several people pay.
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
            "groupId" to "group_id",
            "deletedAt" to "deleted_at",
        )

    private companion object {
        const val MAX_EXPENSE_AGE_YEARS = 5L
    }
}
