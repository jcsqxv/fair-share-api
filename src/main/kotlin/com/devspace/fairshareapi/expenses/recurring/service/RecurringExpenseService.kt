package com.devspace.fairshareapi.expenses.recurring.service

import com.devspace.fairshareapi.audit.domain.AuditAction
import com.devspace.fairshareapi.audit.domain.AuditResourceType
import com.devspace.fairshareapi.audit.service.AuditLogService
import com.devspace.fairshareapi.currencies.service.ExchangeRateService
import com.devspace.fairshareapi.expenses.dto.ExpenseRequest
import com.devspace.fairshareapi.expenses.recurring.domain.Frequency
import com.devspace.fairshareapi.expenses.recurring.domain.RecurringExpense
import com.devspace.fairshareapi.expenses.recurring.domain.RecurringExpensePart
import com.devspace.fairshareapi.expenses.recurring.domain.RecurringExpenseStatus
import com.devspace.fairshareapi.expenses.recurring.domain.Schedule
import com.devspace.fairshareapi.expenses.recurring.dto.RecurringExpenseDTO
import com.devspace.fairshareapi.expenses.recurring.dto.RecurringExpenseRequest
import com.devspace.fairshareapi.expenses.recurring.dto.toDTO
import com.devspace.fairshareapi.expenses.recurring.dto.toExpenseRequest
import com.devspace.fairshareapi.expenses.recurring.repository.RecurringExpenseRepository
import com.devspace.fairshareapi.expenses.service.ExpenseRequestRules
import com.devspace.fairshareapi.groups.domain.MemberRole
import com.devspace.fairshareapi.groups.service.GroupService
import com.devspace.fairshareapi.shared.PageableSanitizer
import com.devspace.fairshareapi.shared.exception.BusinessRuleException
import com.devspace.fairshareapi.shared.exception.EditConflictException
import com.devspace.fairshareapi.shared.exception.InvalidStateTransitionException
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
 * Recurring expenses: templates for expenses that repeat, such as rent. A template is checked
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
        val currency = checkSchedule(groupId, request, keptStartDate = null)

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
                checkPeople(groupId, request.toExpenseRequest(request.startDate))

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
                audit(template, AuditAction.RECURRING_EXPENSE_CREATED, before = null)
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

    /**
     * Replaces the template; expenses already created keep what they were. An active template's next due
     * date is worked out again from today, on the new schedule.
     *
     * An edit made on a version that is no longer the current one is refused, unless it asks for what is already
     * stored, such as a retry whose first answer was lost: that changes nothing.
     */
    @Transactional
    fun update(
        groupId: UUID,
        id: UUID,
        request: RecurringExpenseRequest,
    ): RecurringExpenseDTO {
        val template = lockForChange(groupId, id)
        // Before any other check, as an outdated edit can fail those for reasons its author can't see yet
        val version = recurringExpenseRepository.countUp(id, request.version)
        if (version == null) {
            if (!template.hasContentOf(request)) throw EditConflictException("recurring expense")
            return toDTOs(listOf(template)).single()
        }
        template.version = version

        val before = template.auditSnapshot()
        val currency = checkSchedule(groupId, request, keptStartDate = template.startDate)
        checkPeople(groupId, request.toExpenseRequest(request.startDate))

        template.title = request.title.trim()
        template.amount = request.amount
        template.currency = currency
        template.splitType = request.splitType
        template.eachPaidOwnShare = request.eachPaidOwnShare
        template.category = request.category?.trim()?.ifEmpty { null }
        template.notes = request.notes?.trim()?.ifEmpty { null }
        template.frequency = request.frequency!!
        template.dayOfMonth = request.dayOfMonth
        template.startDate = request.startDate
        template.endDate = request.endDate
        if (template.status == RecurringExpenseStatus.ACTIVE) {
            template.nextDueDate = nextDueFromToday(template)
                ?: throw BusinessRuleException("This schedule has no due date left. End the recurring expense instead.")
        }
        // Emptied and written first, so a person can move to another position without clashing with themselves
        template.payers.clear()
        template.splits.clear()
        recurringExpenseRepository.saveAndFlush(template)
        template.payers.addAll(request.payers.orEmpty().map { RecurringExpensePart(it.userId, it.amount) })
        template.splits.addAll(request.splits.map { RecurringExpensePart(it.userId, it.amount) })
        recurringExpenseRepository.saveAndFlush(template)

        audit(template, AuditAction.RECURRING_EXPENSE_UPDATED, before)
        return toDTOs(listOf(template)).single()
    }

    /** Stops an active template creating expenses, until it is resumed. */
    @Transactional
    fun pause(
        groupId: UUID,
        id: UUID,
    ): RecurringExpenseDTO {
        val template = lockForChange(groupId, id)
        requireStatus(template, RecurringExpenseStatus.ACTIVE, "paused")
        val before = template.auditSnapshot()
        template.status = RecurringExpenseStatus.PAUSED
        template.nextDueDate = null
        template.pausedReason = null
        template.pausedMemberIds = null
        return save(template, AuditAction.RECURRING_EXPENSE_PAUSED, before)
    }

    /**
     * Starts a paused template again from its next due date on or after today: the periods it was paused
     * for are skipped, not created late. Its people are checked again, since someone may have left; a
     * template whose end date has passed ends instead.
     */
    @Transactional
    fun resume(
        groupId: UUID,
        id: UUID,
    ): RecurringExpenseDTO {
        val template = lockForChange(groupId, id)
        requireStatus(template, RecurringExpenseStatus.PAUSED, "resumed")
        checkPeople(groupId, template.toExpenseRequest(today()))
        val before = template.auditSnapshot()
        val next = nextDueFromToday(template)
        template.status = if (next == null) RecurringExpenseStatus.ENDED else RecurringExpenseStatus.ACTIVE
        template.nextDueDate = next
        template.pausedReason = null
        template.pausedMemberIds = null
        val action = if (next == null) AuditAction.RECURRING_EXPENSE_ENDED else AuditAction.RECURRING_EXPENSE_RESUMED
        return save(template, action, before)
    }

    /** Ends a template for good; it is kept, since its expenses link to it. */
    @Transactional
    fun end(
        groupId: UUID,
        id: UUID,
    ): RecurringExpenseDTO {
        val template = lockForChange(groupId, id)
        val before = template.auditSnapshot()
        template.status = RecurringExpenseStatus.ENDED
        template.nextDueDate = null
        template.pausedReason = null
        template.pausedMemberIds = null
        return save(template, AuditAction.RECURRING_EXPENSE_ENDED, before)
    }

    /**
     * Locks the group, then loads the template and checks the caller may change it: its creator or an
     * admin, both still active. An ended template changes no more.
     */
    private fun lockForChange(
        groupId: UUID,
        id: UUID,
    ): RecurringExpense {
        val callerId = userService.getAuthenticatedUserId()
        requireActiveMember(groupId, callerId)

        groupService.internalLockGroup(groupId).requireNotArchived()
        val role = groupService.internalGetActiveRole(groupId, callerId) ?: throw noAccess()
        val template = load(groupId, id)
        if (role != MemberRole.ADMIN && template.createdById != callerId) {
            throw UnauthorizedException("Only the person who set up this recurring expense, or an admin, can change it.")
        }
        if (template.status == RecurringExpenseStatus.ENDED) {
            throw InvalidStateTransitionException("This recurring expense has ended, so it can't be changed.")
        }
        return template
    }

    /** Whether saving [request] would leave the template's content as it is. */
    private fun RecurringExpense.hasContentOf(request: RecurringExpenseRequest): Boolean =
        title == request.title.trim() &&
            amount == request.amount &&
            currency == (request.currency?.uppercase() ?: groupService.internalGetGroupCurrency(groupId)) &&
            splitType == request.splitType &&
            eachPaidOwnShare == request.eachPaidOwnShare &&
            category == request.category?.trim()?.ifEmpty { null } &&
            notes == request.notes?.trim()?.ifEmpty { null } &&
            frequency == request.frequency &&
            dayOfMonth == request.dayOfMonth &&
            startDate == request.startDate &&
            endDate == request.endDate &&
            payers.map { it.userId to it.amount } == request.payers.orEmpty().map { it.userId to it.amount } &&
            splits.map { it.userId to it.amount } == request.splits.map { it.userId to it.amount }

    private fun requireStatus(
        template: RecurringExpense,
        status: RecurringExpenseStatus,
        verb: String,
    ) {
        if (template.status != status) {
            throw InvalidStateTransitionException(
                "This recurring expense is ${template.status.name.lowercase()}, so it can't be $verb.",
            )
        }
    }

    private fun save(
        template: RecurringExpense,
        action: AuditAction,
        before: Map<String, Any?>,
    ): RecurringExpenseDTO {
        template.version = checkNotNull(recurringExpenseRepository.countUp(template.id))
        recurringExpenseRepository.saveAndFlush(template)
        audit(template, action, before)
        return toDTOs(listOf(template)).single()
    }

    private fun audit(
        template: RecurringExpense,
        action: AuditAction,
        before: Map<String, Any?>?,
    ) {
        auditLogService.log(
            groupId = template.groupId,
            action = action,
            resourceType = AuditResourceType.RECURRING_EXPENSE,
            resourceId = template.id,
            beforeState = before,
            afterState = template.auditSnapshot(),
        )
    }

    private fun nextDueFromToday(template: RecurringExpense): LocalDate? =
        Schedule.firstOnOrAfter(template.frequency, template.dayOfMonth, template.startDate, template.endDate, today())

    private fun today(): LocalDate = LocalDate.now(ZoneOffset.UTC)

    /**
     * The schedule's rules, and the currency the template is in. An edit may keep a start date that has
     * passed ([keptStartDate]), but not move it into the past.
     */
    private fun checkSchedule(
        groupId: UUID,
        request: RecurringExpenseRequest,
        keptStartDate: LocalDate?,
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
        if (request.startDate != keptStartDate && request.startDate.isBefore(today())) {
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
        expense: ExpenseRequest,
    ) {
        val members = groupService.internalGetActiveGroupMembers(groupId).map { it.user.id }.toSet()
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
        val ids =
            templates
                .flatMap { t ->
                    listOf(t.createdById) + t.payers.map { it.userId } + t.splits.map { it.userId } + t.pausedMemberIds.orEmpty()
                }.toSet()
        val users = userRepository.findAllById(ids).associate { it.id to UserSummaryDTO(it, imageUrls.avatar(it)) }
        return templates.map { it.toDTO(users) }
    }

    private fun requireActiveMember(
        groupId: UUID,
        userId: UUID,
    ) {
        if (!groupService.isActiveMember(groupId, userId)) throw noAccess()
    }

    private fun noAccess() = UnauthorizedException("You do not have access to this group.")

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
