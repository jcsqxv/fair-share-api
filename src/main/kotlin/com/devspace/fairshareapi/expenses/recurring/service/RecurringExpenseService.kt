package com.devspace.fairshareapi.expenses.recurring.service

import com.devspace.fairshareapi.audit.domain.AuditAction
import com.devspace.fairshareapi.audit.domain.AuditResourceType
import com.devspace.fairshareapi.audit.service.AuditLogService
import com.devspace.fairshareapi.currencies.service.ExchangeRateService
import com.devspace.fairshareapi.expenses.recurring.domain.Frequency
import com.devspace.fairshareapi.expenses.recurring.domain.RecurringExpense
import com.devspace.fairshareapi.expenses.recurring.domain.RecurringExpensePart
import com.devspace.fairshareapi.expenses.recurring.domain.Schedule
import com.devspace.fairshareapi.expenses.recurring.dto.RecurringExpenseDTO
import com.devspace.fairshareapi.expenses.recurring.dto.RecurringExpenseRequest
import com.devspace.fairshareapi.expenses.recurring.dto.toDTO
import com.devspace.fairshareapi.expenses.recurring.repository.RecurringExpenseRepository
import com.devspace.fairshareapi.expenses.service.ExpenseRequestRules
import com.devspace.fairshareapi.groups.service.GroupService
import com.devspace.fairshareapi.shared.PageableSanitizer
import com.devspace.fairshareapi.shared.exception.BusinessRuleException
import com.devspace.fairshareapi.shared.exception.RecurringExpenseNotFoundException
import com.devspace.fairshareapi.shared.exception.UnauthorizedException
import com.devspace.fairshareapi.shared.idempotency.IdempotencyScope
import com.devspace.fairshareapi.shared.idempotency.IdempotencyService
import com.devspace.fairshareapi.shared.idempotency.IdempotentResult
import com.devspace.fairshareapi.shared.storage.ImageUrls
import com.devspace.fairshareapi.users.dto.UserSummaryDTO
import com.devspace.fairshareapi.users.repository.UserRepository
import com.devspace.fairshareapi.users.service.UserService
import org.springframework.data.domain.Page
import org.springframework.data.domain.PageImpl
import org.springframework.data.domain.Pageable
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

/**
 * Recurring expenses (FS-067): templates for expenses that repeat, such as rent. A template is checked
 * as an expense would be when it is set up, against the group's active members.
 */
@Service
class RecurringExpenseService(
    private val recurringExpenseRepository: RecurringExpenseRepository,
    private val groupService: GroupService,
    private val userService: UserService,
    private val userRepository: UserRepository,
    private val exchangeRateService: ExchangeRateService,
    private val auditLogService: AuditLogService,
    private val idempotencyService: IdempotencyService,
    private val imageUrls: ImageUrls,
) {
    /** Sets up a template. A repeat with the same [idempotencyKey] and request returns the first result. */
    @Transactional
    fun create(
        groupId: UUID,
        request: RecurringExpenseRequest,
        idempotencyKey: UUID?,
    ): IdempotentResult<RecurringExpenseDTO> {
        val callerId = userService.getAuthenticatedUserId()
        requireActiveMember(groupId, callerId)
        val currency = checkBeforeLock(groupId, request)

        val result =
            idempotencyService.run(
                userId = callerId,
                key = idempotencyKey,
                scope = IdempotencyScope.RECURRING_EXPENSE_CREATE,
                request = mapOf("groupId" to groupId, "body" to request),
                resultType = UUID::class.java,
            ) {
                // Lock before reading the members, so the checks below see any change that finished first
                groupService.internalLockGroup(groupId).requireNotArchived()
                requireActiveMember(groupId, callerId)
                checkPeople(groupId, request)

                val template =
                    recurringExpenseRepository.saveAndFlush(
                        RecurringExpense(
                            groupId = groupId,
                            createdById = callerId,
                            title = request.title.trim(),
                            amount = request.amount,
                            currency = currency,
                            splitType = request.splitType,
                            eachPaidOwnShare = request.eachPaidOwnShare,
                            category = request.category?.trim()?.ifEmpty { null },
                            notes = request.notes?.trim()?.ifEmpty { null },
                            frequency = request.frequency!!,
                            dayOfMonth = request.dayOfMonth,
                            startDate = request.startDate,
                            endDate = request.endDate,
                            nextDueDate = firstDue(request),
                            payers =
                                request.payers
                                    .orEmpty()
                                    .map { RecurringExpensePart(it.userId, it.amount) }
                                    .toMutableList(),
                            splits = request.splits.map { RecurringExpensePart(it.userId, it.amount) }.toMutableList(),
                        ),
                    )
                auditLogService.log(
                    groupId = groupId,
                    action = AuditAction.RECURRING_EXPENSE_CREATED,
                    resourceType = AuditResourceType.RECURRING_EXPENSE,
                    resourceId = template.id,
                    beforeState = null,
                    afterState = template.auditSnapshot(),
                )
                template.id
            }
        return IdempotentResult(toDTOs(listOf(load(groupId, result.body))).single(), result.replayed)
    }

    @Transactional(readOnly = true)
    fun get(
        groupId: UUID,
        id: UUID,
    ): RecurringExpenseDTO {
        requireActiveMember(groupId, userService.getAuthenticatedUserId())
        return toDTOs(listOf(load(groupId, id))).single()
    }

    /** The group's templates, newest first unless sorted by `createdAt`, `nextDueDate` or `title`. */
    @Transactional(readOnly = true)
    fun list(
        groupId: UUID,
        pageable: Pageable,
    ): Page<RecurringExpenseDTO> {
        requireActiveMember(groupId, userService.getAuthenticatedUserId())
        val page = PageableSanitizer.sanitize(pageable, allowedSorts = SORTABLE, tiebreakerColumn = "id")
        val templates = recurringExpenseRepository.findByGroupId(groupId, page)
        return PageImpl(toDTOs(templates.content), page, templates.totalElements)
    }

    /** The schedule's rules, and the currency the template is in; none of it needs the group's lock. */
    private fun checkBeforeLock(
        groupId: UUID,
        request: RecurringExpenseRequest,
    ): String {
        when (request.frequency!!) {
            Frequency.MONTHLY -> {
                if (request.dayOfMonth == null) {
                    throw BusinessRuleException("A monthly recurring expense needs a day of the month from 1 to 28.")
                }
            }

            Frequency.WEEKLY -> {
                if (request.dayOfMonth != null) {
                    throw BusinessRuleException(
                        "A weekly recurring expense repeats on its start date's weekday, so it takes no day of the month.",
                    )
                }
            }
        }
        if (request.startDate.isBefore(LocalDate.now(ZoneOffset.UTC))) {
            throw BusinessRuleException("The start date can't be in the past.")
        }
        if (request.endDate?.isBefore(request.startDate) == true) {
            throw BusinessRuleException("The end date can't be before the start date.")
        }
        if (firstDue(request) == null) {
            throw BusinessRuleException("This schedule would never create an expense: its first due date is after the end date.")
        }

        val groupCurrency = groupService.internalGetGroupCurrency(groupId)
        val currency = request.currency?.uppercase() ?: groupCurrency
        if (currency != groupCurrency) exchangeRateService.validateCurrencyCode(currency)
        return currency
    }

    /** The payers and shares follow the rules for an expense, and are all active members. */
    private fun checkPeople(
        groupId: UUID,
        request: RecurringExpenseRequest,
    ) {
        val members = groupService.internalGetActiveGroupMembers(groupId).map { it.user.id }.toSet()
        val expense = request.toExpenseRequest(request.startDate)
        ExpenseRequestRules.checkPeople(expense, members)
        ExpenseRequestRules.originalPayments(expense, ExpenseRequestRules.originalShares(expense))
    }

    private fun firstDue(request: RecurringExpenseRequest): LocalDate? =
        Schedule.firstOnOrAfter(request.frequency!!, request.dayOfMonth, request.startDate, request.endDate, request.startDate)

    private fun load(
        groupId: UUID,
        id: UUID,
    ): RecurringExpense = recurringExpenseRepository.findByIdAndGroupId(id, groupId) ?: throw RecurringExpenseNotFoundException(id)

    /** Responses for [templates], with every person on them loaded in one query. */
    private fun toDTOs(templates: List<RecurringExpense>): List<RecurringExpenseDTO> {
        if (templates.isEmpty()) return emptyList()
        val ids = templates.flatMap { t -> listOf(t.createdById) + t.payers.map { it.userId } + t.splits.map { it.userId } }.toSet()
        val users = userRepository.findAllById(ids).associate { it.id to UserSummaryDTO(it, imageUrls.avatar(it)) }
        return templates.map { it.toDTO(users) }
    }

    private fun requireActiveMember(
        groupId: UUID,
        userId: UUID,
    ) {
        if (!groupService.isActiveMember(groupId, userId)) throw UnauthorizedException("You do not have access to this group.")
    }

    private fun RecurringExpense.auditSnapshot() =
        mapOf(
            "title" to title,
            "amount" to amount,
            "currency" to currency,
            "frequency" to frequency.name,
            "dayOfMonth" to dayOfMonth,
            "startDate" to startDate.toString(),
            "endDate" to endDate?.toString(),
            "status" to status.name,
            "payers" to payers.map { mapOf("userId" to it.userId, "amount" to it.amount) },
            "splits" to splits.map { mapOf("userId" to it.userId, "amount" to it.amount) },
        )
}

// The fields the template list can be sorted by; anything else is a 400
private val SORTABLE = mapOf("createdAt" to "createdAt", "nextDueDate" to "nextDueDate", "title" to "title")
