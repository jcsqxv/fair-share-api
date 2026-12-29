package com.devspace.fairshareapi.expenses.service

import com.devspace.fairshareapi.audit.domain.AuditAction
import com.devspace.fairshareapi.audit.domain.AuditResourceType
import com.devspace.fairshareapi.audit.service.AuditLogService
import com.devspace.fairshareapi.comments.repository.CommentRepository
import com.devspace.fairshareapi.currencies.service.ExchangeRateService
import com.devspace.fairshareapi.expenses.domain.Expense
import com.devspace.fairshareapi.expenses.domain.ExpensePayer
import com.devspace.fairshareapi.expenses.domain.ExpenseSplit
import com.devspace.fairshareapi.expenses.dto.ExpenseDetailDTO
import com.devspace.fairshareapi.expenses.dto.ExpenseFilterRequest
import com.devspace.fairshareapi.expenses.dto.ExpenseRequest
import com.devspace.fairshareapi.expenses.dto.ExpenseSummaryDTO
import com.devspace.fairshareapi.expenses.dto.toDetailDTO
import com.devspace.fairshareapi.expenses.dto.toSummaryDTO
import com.devspace.fairshareapi.expenses.objections.service.ExpenseDetails
import com.devspace.fairshareapi.expenses.objections.service.ExpenseHoldService
import com.devspace.fairshareapi.expenses.objections.service.HeldAmounts
import com.devspace.fairshareapi.expenses.objections.service.HeldPart
import com.devspace.fairshareapi.expenses.objections.service.ObjectionService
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
import com.devspace.fairshareapi.notifications.service.NotificationTexts
import com.devspace.fairshareapi.shared.PageableSanitizer
import com.devspace.fairshareapi.shared.SearchPattern
import com.devspace.fairshareapi.shared.exception.BusinessRuleException
import com.devspace.fairshareapi.shared.exception.EditConflictException
import com.devspace.fairshareapi.shared.exception.ExpenseNotFoundException
import com.devspace.fairshareapi.shared.exception.FormerMemberBalanceException
import com.devspace.fairshareapi.shared.exception.UnauthorizedException
import com.devspace.fairshareapi.shared.idempotency.IdempotencyScope
import com.devspace.fairshareapi.shared.idempotency.IdempotencyService
import com.devspace.fairshareapi.shared.idempotency.IdempotentResult
import com.devspace.fairshareapi.shared.storage.ImageUrls
import com.devspace.fairshareapi.users.domain.User
import com.devspace.fairshareapi.users.dto.UserSummaryDTO
import com.devspace.fairshareapi.users.repository.UserRepository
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
    private val expenseDetails: ExpenseDetails,
    private val expenseHoldService: ExpenseHoldService,
    private val objectionService: ObjectionService,
    private val groupService: GroupService,
    private val userService: UserService,
    private val userRepository: UserRepository,
    private val auditLogService: AuditLogService,
    private val notificationService: NotificationService,
    private val exchangeRateService: ExchangeRateService,
    private val imageUrls: ImageUrls,
    private val idempotencyService: IdempotencyService,
    private val commentRepository: CommentRepository,
) {
    /**
     * [createExpense] at most once per [idempotencyKey]: a repeat with the same key and request returns the
     * first result, with its creator as they are now, without saving again. The key is claimed in this same transaction.
     */
    @Transactional
    fun createExpense(
        groupId: UUID,
        request: ExpenseRequest,
        idempotencyKey: UUID?,
    ): IdempotentResult<ExpenseDetailDTO> {
        val result =
            idempotencyService.run(
                userId = userService.getAuthenticatedUserId(),
                key = idempotencyKey,
                scope = IdempotencyScope.EXPENSE_CREATE,
                request = mapOf("groupId" to groupId, "body" to request),
                resultType = ExpenseDetailDTO::class.java,
            ) { createExpense(groupId, request) }
        if (!result.replayed) return result

        // The caller is the creator. Their stored avatar link may have expired, so make a new one
        val creator = userService.getAuthenticatedUser()
        return result.copy(body = result.body.copy(createdBy = UserSummaryDTO(creator, imageUrls.avatar(creator))))
    }

    @Transactional
    fun createExpense(
        groupId: UUID,
        request: ExpenseRequest,
    ): ExpenseDetailDTO = createExpenseAs(userService.getAuthenticatedUser(), groupId, request, occurrence = null)

    /**
     * Adds an expense as [user], who must be an active member. The daily job adds a recurring expense's
     * expenses as the person who set it up, with the [occurrence] each one is.
     */
    @Transactional
    fun createExpenseAs(
        user: User,
        groupId: UUID,
        request: ExpenseRequest,
        occurrence: Occurrence?,
    ): ExpenseDetailDTO {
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

        ExpenseRequestRules.checkPeople(request, usersById.keys)

        val participants = request.splits.map { usersById.getValue(it.userId) }
        val originalShares = ExpenseRequestRules.originalShares(request)
        val originalPaid = ExpenseRequestRules.originalPayments(request, originalShares)
        val payers = originalPaid.map { usersById.getValue(it.first) }
        val converted = convert(request, originalPaid.map { it.second }, originalShares, conversion, groupCurrency)

        val expense = saveExpense(group, user, request, conversion, converted.total, occurrence)
        val savedPayers = savePayers(expense, payers, originalPaid.map { it.second }, converted.paid)
        val splits = saveSplits(expense, participants, originalShares, converted.shares)

        dispatchAuditLog(expense, savedPayers, user.id)
        dispatchNotifications(expense, (payers + participants).map { it.id }, user)

        return expense.toDetailDTO(savedPayers, splits, emptyList(), imageUrls)
    }

    /**
     * Replaces the whole expense. If the money is unchanged (payers, amounts, currency, rate, date, split
     * type and shares), the shares are kept and only the descriptive fields change.
     *
     * An edit made on a version that is no longer the current one is refused. The exception is one that asks for
     * what is already stored, such as a retry whose first answer was lost: it changes nothing and tells nobody.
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

        val oldSplits = expenseSplitRepository.findAllWithUserByExpenseId(expenseId)
        val oldPayers = expensePayerRepository.findAllWithUserByExpenseId(expenseId)

        // Before any other check, as an outdated edit can fail those for reasons its author can't see yet
        val version = expenseRepository.countUp(expenseId, request.version)
        if (version == null) {
            if (!expense.hasContentOf(request, requestCurrency, oldPayers, oldSplits)) throw EditConflictException("expense")
            return expenseDetails.of(expense, oldPayers, oldSplits, userId)
        }
        expense.version = version

        // Another edit may have changed the currency or date while this one waited for the lock
        val conversion =
            fetched
                ?: if (ExpenseRateKey(expense.originalCurrency, expense.expenseDate).matches(requestCurrency, request.expenseDate)) {
                    Conversion(expense.originalCurrency, expense.exchangeRate, expense.rateDate)
                } else {
                    resolveConversion(request, groupCurrency)
                }

        val activeMembers = groupService.internalGetActiveGroupMembers(groupId)
        val activeUserIds = activeMembers.map { it.user.id }.toSet()

        // People already on the expense may stay on it after leaving, as long as their balance doesn't change
        val usersById =
            (oldSplits.map { it.user } + oldPayers.map { it.user } + activeMembers.map { it.user }).associateBy { it.id }
        val allowedIds = activeUserIds + oldSplits.map { it.user.id } + oldPayers.map { it.user.id }
        ExpenseRequestRules.checkPeople(request, allowedIds)

        val participants = request.splits.map { usersById.getValue(it.userId) }
        val originalShares = ExpenseRequestRules.originalShares(request)
        val originalPaid = ExpenseRequestRules.originalPayments(request, originalShares)
        val payers = originalPaid.map { usersById.getValue(it.first) }
        val converted = convert(request, originalPaid.map { it.second }, originalShares, conversion, groupCurrency)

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

        // What each person had and gets: their payment and their share, each as entered and in the group's currency
        val oldParts =
            parts(
                oldPayers.map {
                    Triple(it.user.id, it.originalAmount, it.amount)
                },
                oldSplits.map { Triple(it.user.id, it.originalAmount, it.amount) },
            )
        val newParts =
            parts(
                payers.indices.map { Triple(payers[it].id, originalPaid[it].second, converted.paid[it]) },
                participants.indices.map { Triple(participants[it].id, originalShares[it], converted.shares[it]) },
            )
        val samePayers = oldPayers.map { it.user.id }.toSet() == payers.map { it.id }.toSet()
        val changedFor = (oldParts.keys + newParts.keys).filterTo(mutableSetOf()) { !samePayers || oldParts[it] != newParts[it] }

        // An edit that changes the expense for someone who objected ends their objection; any other keeps it
        val (ended, kept) = objectionService.findOpen(expenseId).partition { it.user.id in changedFor }
        val onHold =
            HeldAmounts.workOut(
                paid = payers.indices.map { HeldPart(payers[it].id, converted.paid[it], oldPayers.onHoldOf(payers[it].id)) },
                shares =
                    participants.indices.map { i ->
                        val id = participants[i].id
                        HeldPart(id, converted.shares[i], oldSplits.find { it.user.id == id }?.onHold ?: 0L)
                    },
                objectors = kept.map { it.user.id }.toSet(),
                // Someone who left keeps what is on hold for them only while their part stays as it is
                gone = newParts.keys.filterTo(mutableSetOf()) { it !in activeUserIds && oldParts[it] == newParts[it] },
            )

        val before = countedPositions(oldPayers, oldSplits)
        val after =
            if (moneyUnchanged) {
                before
            } else {
                netPositions(
                    payers.indices.map { payers[it].id to converted.paid[it] - onHold.paid.getValue(payers[it].id) },
                    participants.indices.map { participants[it].id to converted.shares[it] - onHold.shares.getValue(participants[it].id) },
                )
            }
        requireNoFormerMemberAffected(before, after, activeUserIds, usersById, "edited")

        expense.title = request.title.trim()
        expense.category = request.category?.trim()?.ifEmpty { null }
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
                val now = Instant.now()
                val changedAt =
                    (oldPayers.associate { it.user.id to it.changedAt } + oldSplits.associate { it.user.id to it.changedAt }) +
                        changedFor.associateWith { now }
                objectionService.endAfterEdit(ended, expense, oldPayers.map { it.user.id } + expense.createdBy.id, caller.user, now)
                savePayers(expense, payers, originalPaid.map { it.second }, converted.paid, onHold.paid, changedAt) to
                    saveSplits(expense, participants, originalShares, converted.shares, onHold.shares, changedAt)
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
            notificationService.notify(
                userIds = recipients,
                type = NotificationType.EXPENSE_EDITED,
                message = NotificationTexts.expenseEdited(caller.user.id, expense.title, expense.amount, group.currency),
                groupId = groupId,
                resourceType = ResourceType.EXPENSE,
                resourceId = expense.id,
            )
        }

        return expenseDetails.of(expense, savedPayers, splits, userId)
    }

    /** Whether saving [request], in [currency], would leave the expense as it is. */
    private fun Expense.hasContentOf(
        request: ExpenseRequest,
        currency: String,
        payers: List<ExpensePayer>,
        splits: List<ExpenseSplit>,
    ): Boolean {
        // Only that the request is complete: who may be on the expense doesn't matter when nothing is saved
        ExpenseRequestRules.checkPeople(request, (request.payers.orEmpty().map { it.userId } + request.splits.map { it.userId }).toSet())
        val shares = ExpenseRequestRules.originalShares(request)
        return title == request.title.trim() &&
            category == request.category?.trim()?.ifEmpty { null } &&
            notes == request.notes?.trim() &&
            originalAmount == request.amount &&
            originalCurrency.equals(currency, ignoreCase = true) &&
            expenseDate == request.expenseDate &&
            splitType == request.splitType &&
            payers.associate { it.user.id to it.originalAmount } == ExpenseRequestRules.originalPayments(request, shares).toMap() &&
            splits.associate { it.user.id to it.originalAmount } ==
            request.splits
                .map { it.userId }
                .zip(shares)
                .toMap()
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

    private fun saveExpense(
        group: Group,
        createdBy: User,
        request: ExpenseRequest,
        conversion: Conversion,
        groupAmount: Long,
        occurrence: Occurrence?,
    ): Expense {
        val expense =
            Expense(
                group = group,
                title = request.title.trim(),
                amount = groupAmount,
                splitType = request.splitType,
                category = request.category?.trim()?.ifEmpty { null },
                expenseDate = request.expenseDate,
                notes = request.notes?.trim(),
                createdBy = createdBy,
                deletedAt = null,
                originalCurrency = conversion.currency,
                originalAmount = request.amount,
                exchangeRate = conversion.rate,
                rateDate = conversion.rateDate,
                recurringExpenseId = occurrence?.recurringExpenseId,
                occurrenceDate = occurrence?.date,
            )
        return expenseRepository.save(expense)
    }

    private fun savePayers(
        expense: Expense,
        payers: List<User>,
        originalPaid: List<Long>,
        groupPaid: List<Long>,
        onHold: Map<UUID, Long> = emptyMap(),
        changedAt: Map<UUID, Instant?> = emptyMap(),
    ): List<ExpensePayer> =
        expensePayerRepository.saveAll(
            payers.mapIndexed { index, payer ->
                ExpensePayer(
                    expense = expense,
                    user = payer,
                    amount = groupPaid[index],
                    originalAmount = originalPaid[index],
                    onHold = onHold[payer.id] ?: 0L,
                    changedAt = changedAt[payer.id],
                )
            },
        )

    private fun saveSplits(
        expense: Expense,
        participants: List<User>,
        originalShares: List<Long>,
        groupShares: List<Long>,
        onHold: Map<UUID, Long> = emptyMap(),
        changedAt: Map<UUID, Instant?> = emptyMap(),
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
                    onHold = onHold[participant.id] ?: 0L,
                    changedAt = changedAt[participant.id],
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
        actorId: UUID,
    ) {
        auditLogService.log(
            groupId = expense.group.id,
            action = AuditAction.EXPENSE_CREATED,
            resourceType = AuditResourceType.EXPENSE,
            resourceId = expense.id,
            beforeState = null,
            afterState =
                listOfNotNull(
                    "amount" to expense.amount,
                    "title" to expense.title,
                    "payers" to payers.auditSnapshot(),
                    expense.recurringExpenseId?.let { "recurringExpenseId" to it },
                ).toMap(),
            actorId = actorId,
        )
    }

    /** Everyone who paid or shares the expense, except whoever added it; all are active members. */
    private fun dispatchNotifications(
        expense: Expense,
        involved: List<UUID>,
        creator: User,
    ) {
        notificationService.notify(
            userIds = involved.toSet() - creator.id,
            type = NotificationType.EXPENSE_ADDED,
            message =
                NotificationTexts.expenseAdded(
                    creator.id,
                    expense.title,
                    expense.amount,
                    expense.group.currency,
                    recurring = expense.recurringExpenseId != null,
                ),
            groupId = expense.group.id,
            resourceType = ResourceType.EXPENSE,
            resourceId = expense.id,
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

        return expenseDetails.of(
            expense,
            expensePayerRepository.findAllWithUserByExpenseId(expenseId),
            expenseSplitRepository.findAllWithUserByExpenseId(expenseId),
            userId,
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
        val before = countedPositions(payers, splits)
        requireNoFormerMemberAffected(before, emptyMap(), activeUserIds, usersById, "deleted")

        expense.version = checkNotNull(expenseRepository.countUp(expenseId))
        expense.deletedAt = Instant.now()
        expense.deletedBy = caller.user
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
            notificationService.notify(
                userIds = recipients,
                type = NotificationType.EXPENSE_DELETED,
                message = NotificationTexts.expenseDeleted(caller.user.id, expense.title, expense.amount, group.currency),
                groupId = groupId,
                resourceType = ResourceType.EXPENSE,
                resourceId = expense.id,
            )
        }
    }

    /**
     * Brings a deleted expense back with what it had, its rate included. One that isn't deleted is returned as it
     * is, so a repeat, or a second person restoring it at the same time, changes nothing.
     */
    @Transactional
    fun restoreExpense(
        groupId: UUID,
        expenseId: UUID,
    ): ExpenseDetailDTO {
        val userId = userService.getAuthenticatedUserId()

        if (!groupService.isActiveMember(groupId, userId)) {
            throw UnauthorizedException("You do not have access to this group.")
        }

        // Lock before reading anything below, so a second restore waits and then finds the expense back
        val group = groupService.internalLockGroup(groupId)

        val caller =
            groupService.internalGetActiveMember(groupId, userId)
                ?: throw UnauthorizedException("You do not have access to this group.")

        val expense =
            expenseRepository.findByIdAndGroupIdIncludingDeleted(expenseId, groupId)
                ?: throw ExpenseNotFoundException(expenseId)

        if (expense.createdBy.id != userId && caller.role != MemberRole.ADMIN) {
            throw UnauthorizedException("Only the person who added this expense or an admin can restore it.")
        }

        val payers = expensePayerRepository.findAllWithUserByExpenseId(expenseId)
        val splits = expenseSplitRepository.findAllWithUserByExpenseId(expenseId)
        val deletedAt = expense.deletedAt ?: return expenseDetails.of(expense, payers, splits, userId)

        group.requireNotArchived()

        val activeUserIds = groupService.internalGetActiveGroupMembers(groupId).map { it.user.id }.toSet()
        val usersById = (splits.map { it.user } + payers.map { it.user }).associateBy { it.id }
        val objectors = objectionService.findOpen(expenseId).map { it.user.id }.toSet()
        expenseHoldService.workOutAgain(groupId, payers, splits, objectors)
        val after = countedPositions(payers, splits)
        val affected = formerMembersAffected(emptyMap(), after, activeUserIds, usersById)
        if (affected.isNotEmpty()) throw FormerMemberBalanceException(affected)

        expense.version = checkNotNull(expenseRepository.countUp(expenseId))
        expense.deletedAt = null
        expense.deletedBy = null
        expenseRepository.saveAndFlush(expense)

        auditLogService.log(
            groupId = groupId,
            action = AuditAction.EXPENSE_RESTORED,
            resourceType = AuditResourceType.EXPENSE,
            resourceId = expense.id,
            beforeState = mapOf("deletedAt" to deletedAt.toString()),
            afterState = mapOf("amount" to expense.amount, "title" to expense.title),
        )

        val recipients = after.keys.filter { it in activeUserIds && it != userId }
        if (recipients.isNotEmpty()) {
            notificationService.notify(
                userIds = recipients,
                type = NotificationType.EXPENSE_RESTORED,
                message = NotificationTexts.expenseRestored(caller.user.id, expense.title, expense.amount, group.currency),
                groupId = groupId,
                resourceType = ResourceType.EXPENSE,
                resourceId = expense.id,
            )
        }

        return expenseDetails.of(expense, payers, splits, userId)
    }

    /** Each person's payment and share, as entered and in the group's currency; null for one they don't have. */
    private fun parts(
        paid: List<Triple<UUID, Long, Long>>,
        shares: List<Triple<UUID, Long, Long>>,
    ): Map<UUID, Pair<Pair<Long, Long>?, Pair<Long, Long>?>> {
        val paidBy = paid.associate { (id, original, group) -> id to (original to group) }
        val shareOf = shares.associate { (id, original, group) -> id to (original to group) }
        return (paidBy.keys + shareOf.keys).associateWith { paidBy[it] to shareOf[it] }
    }

    private fun List<ExpensePayer>.onHoldOf(userId: UUID): Long = find { it.user.id == userId }?.onHold ?: 0L

    /** [netPositions] of a saved expense, without what is on hold, as in the balances. */
    private fun countedPositions(
        payers: List<ExpensePayer>,
        splits: List<ExpenseSplit>,
    ) = netPositions(payers.map { it.user.id to it.amount - it.onHold }, splits.map { it.user.id to it.amount - it.onHold })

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
        val names = formerMembersAffected(before, after, activeUserIds, usersById)
        if (names.isEmpty()) return

        throw BusinessRuleException(
            "This expense can't be $action because it would change the balance of " +
                "${names.joinToString(", ")}, who is no longer in the group.",
        )
    }

    /** The names, in order, of people no longer in the group whose balance a change would alter. */
    private fun formerMembersAffected(
        before: Map<UUID, Long>,
        after: Map<UUID, Long>,
        activeUserIds: Set<UUID>,
        usersById: Map<UUID, User>,
    ): List<String> =
        (before.keys + after.keys)
            .filter { it !in activeUserIds && (after[it] ?: 0L) != (before[it] ?: 0L) }
            .map { usersById[it]?.displayName ?: it.toString() }
            .sorted()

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
                category = filter.category?.trim()?.ifEmpty { null },
                payerId = filter.payerId,
                fromDate = filter.fromDate,
                toDate = filter.toDate,
                includeDeleted = filter.includeDeleted,
                pattern = SearchPattern.containing(filter.q),
                pageable = sanitizedPageable,
            )

        if (expensesPage.isEmpty) {
            return PageImpl(emptyList(), sanitizedPageable, expensesPage.totalElements)
        }

        val expenseIds = expensesPage.content.map { it.id }
        val splits = expenseSplitRepository.findByExpenseIdInAndUserIdIncludingDeleted(expenseIds, userId)
        val splitMap = splits.associateBy { it.expense.id }
        val payersByExpense = expensePayerRepository.findAllWithUserByExpenseIdIn(expenseIds).groupBy { it.expense.id }

        val commentCounts = commentRepository.countOnExpenses(expenseIds).associate { it.onId to it.comments }

        val people =
            userRepository
                .findAllById(expensesPage.content.flatMap { listOfNotNull(it.createdBy.id, it.deletedBy?.id) }.toSet())
                .associate { it.id to UserSummaryDTO(it, imageUrls.avatar(it)) }

        val dtos =
            expensesPage.content.map { expense ->
                expense.toSummaryDTO(
                    payers = payersByExpense[expense.id].orEmpty(),
                    split = splitMap[expense.id],
                    creator = people.getValue(expense.createdBy.id),
                    deleter = expense.deletedBy?.let { people.getValue(it.id) },
                    commentCount = commentCounts[expense.id] ?: 0L,
                )
            }

        return PageImpl(dtos, sanitizedPageable, expensesPage.totalElements)
    }

    /** The categories the group's expenses use, each listed once whatever its case. */
    @Transactional(readOnly = true)
    fun getCategories(groupId: UUID): List<String> {
        if (!groupService.isActiveMember(groupId, userService.getAuthenticatedUserId())) {
            throw UnauthorizedException("You do not have access to view this group.")
        }
        return expenseRepository.findCategories(groupId)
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

/** One due date of a recurring expense, which an expense it creates records. */
data class Occurrence(
    val recurringExpenseId: UUID,
    val date: LocalDate,
)
