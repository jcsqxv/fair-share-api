package com.devspace.fairshareapi.expenses.recurring.service

import com.devspace.fairshareapi.audit.domain.AuditAction
import com.devspace.fairshareapi.audit.domain.AuditResourceType
import com.devspace.fairshareapi.audit.service.AuditLogService
import com.devspace.fairshareapi.expenses.recurring.domain.RecurringExpense
import com.devspace.fairshareapi.expenses.recurring.domain.RecurringExpenseStatus
import com.devspace.fairshareapi.expenses.recurring.domain.Schedule
import com.devspace.fairshareapi.expenses.recurring.dto.toExpenseRequest
import com.devspace.fairshareapi.expenses.recurring.repository.RecurringExpenseRepository
import com.devspace.fairshareapi.expenses.repository.ExpenseRepository
import com.devspace.fairshareapi.expenses.service.ExpenseService
import com.devspace.fairshareapi.expenses.service.Occurrence
import com.devspace.fairshareapi.groups.domain.MemberRole
import com.devspace.fairshareapi.groups.service.GroupService
import com.devspace.fairshareapi.notifications.domain.NotificationType
import com.devspace.fairshareapi.notifications.domain.ResourceType
import com.devspace.fairshareapi.notifications.service.NotificationService
import com.devspace.fairshareapi.notifications.service.NotificationTexts
import com.devspace.fairshareapi.users.domain.User
import com.devspace.fairshareapi.users.repository.UserRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.util.UUID

/** Why a recurring expense can't create its expense until someone changes it, such as a member leaving. */
class RecurringExpenseBlockedException(
    val reason: String,
) : RuntimeException(reason)

/**
 * The daily job's steps for one recurring expense (FS-067), each in its own transaction, so a failure
 * undoes only that step.
 */
@Service
class RecurringOccurrenceService(
    private val recurringExpenseRepository: RecurringExpenseRepository,
    private val expenseRepository: ExpenseRepository,
    private val expenseService: ExpenseService,
    private val groupService: GroupService,
    private val userRepository: UserRepository,
    private val auditLogService: AuditLogService,
    private val notificationService: NotificationService,
) {
    /**
     * Creates the template's next expense if it falls due by [today], as the person who set it up, then
     * moves the due date on, ending the template after its last period. Returns false when nothing was
     * due. A period that already has its expense, even a deleted one, is not created again.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun createNext(
        id: UUID,
        today: LocalDate,
    ): Boolean {
        val template = lock(id) ?: return false
        val due = template.nextDueDate
        if (template.status != RecurringExpenseStatus.ACTIVE || due == null || due.isAfter(today)) return false

        if (!expenseRepository.existsOccurrence(id, due)) {
            val creator = requireCanCreate(template)
            expenseService.createExpenseAs(creator, template.groupId, template.toExpenseRequest(due), Occurrence(id, due))
        }

        val next = Schedule.after(template.frequency, template.dayOfMonth, template.startDate, template.endDate, due)
        template.nextDueDate = next
        if (next == null) template.status = RecurringExpenseStatus.ENDED
        recurringExpenseRepository.saveAndFlush(template)
        if (next == null) {
            audit(template, AuditAction.RECURRING_EXPENSE_ENDED, before = mapOf("status" to "ACTIVE", "nextDueDate" to due))
        }
        return true
    }

    /**
     * Pauses an active template that can't go on, with the [reason], and tells its creator, or the group's
     * admins once the creator has left.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun pause(
        id: UUID,
        reason: String,
    ) {
        val template = lock(id) ?: return
        if (template.status != RecurringExpenseStatus.ACTIVE) return

        val before = mapOf("status" to "ACTIVE", "nextDueDate" to template.nextDueDate)
        template.status = RecurringExpenseStatus.PAUSED
        template.nextDueDate = null
        template.pausedReason = reason.take(MAX_REASON_LENGTH)
        recurringExpenseRepository.saveAndFlush(template)
        audit(template, AuditAction.RECURRING_EXPENSE_PAUSED, before)

        val members = groupService.internalGetActiveGroupMembers(template.groupId)
        val recipients =
            members.firstOrNull { it.user.id == template.createdById }?.let { listOf(it.user.id) }
                ?: members.filter { it.role == MemberRole.ADMIN }.map { it.user.id }
        notificationService.notify(
            userIds = recipients,
            type = NotificationType.RECURRING_EXPENSE_PAUSED,
            message = NotificationTexts.recurringExpensePaused(template.title, template.pausedReason!!),
            groupId = template.groupId,
            resourceType = ResourceType.RECURRING_EXPENSE,
            resourceId = template.id,
            email = true,
        )
    }

    // Locks the group, as every change to it does, then reads the template afresh
    private fun lock(id: UUID): RecurringExpense? {
        val groupId = recurringExpenseRepository.findGroupId(id) ?: return null
        groupService.internalLockGroup(groupId)
        return recurringExpenseRepository.findById(id).orElse(null)
    }

    /** The template's creator, once the group is open and everyone on the template is still a member. */
    private fun requireCanCreate(template: RecurringExpense): User {
        if (groupService.internalIsArchived(template.groupId)) {
            throw RecurringExpenseBlockedException("The group is archived.")
        }
        val active = groupService.internalGetActiveGroupMembers(template.groupId).associate { it.user.id to it.user }
        val creator =
            active[template.createdById]
                ?: throw RecurringExpenseBlockedException("The person who set up this recurring expense has left the group.")

        val gone = (template.payers + template.splits).map { it.userId }.distinct().filterNot { it in active }
        if (gone.isNotEmpty()) {
            val names = userRepository.findAllById(gone).map { it.displayName }.sorted()
            val verb = if (names.size == 1) "is" else "are"
            throw RecurringExpenseBlockedException("${names.joinToString(", ")} $verb not an active member of the group.")
        }
        return creator
    }

    private fun audit(
        template: RecurringExpense,
        action: AuditAction,
        before: Map<String, Any?>,
    ) {
        auditLogService.log(
            groupId = template.groupId,
            action = action,
            resourceType = AuditResourceType.RECURRING_EXPENSE,
            resourceId = template.id,
            beforeState = before,
            afterState =
                mapOf(
                    "status" to template.status.name,
                    "nextDueDate" to template.nextDueDate,
                    "pausedReason" to template.pausedReason,
                    "source" to "RECURRING_EXPENSE_JOB",
                ),
            actorId = template.createdById,
        )
    }

    private companion object {
        const val MAX_REASON_LENGTH = 500
    }
}
