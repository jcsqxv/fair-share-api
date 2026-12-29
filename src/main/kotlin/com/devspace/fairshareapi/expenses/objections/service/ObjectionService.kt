package com.devspace.fairshareapi.expenses.objections.service

import com.devspace.fairshareapi.audit.domain.AuditAction
import com.devspace.fairshareapi.audit.domain.AuditResourceType
import com.devspace.fairshareapi.audit.service.AuditLogService
import com.devspace.fairshareapi.expenses.domain.Expense
import com.devspace.fairshareapi.expenses.domain.ExpensePayer
import com.devspace.fairshareapi.expenses.domain.ExpenseSplit
import com.devspace.fairshareapi.expenses.dto.ExpenseDetailDTO
import com.devspace.fairshareapi.expenses.objections.domain.ExpenseObjection
import com.devspace.fairshareapi.expenses.objections.domain.ObjectionEnd
import com.devspace.fairshareapi.expenses.objections.domain.ObjectionStatus
import com.devspace.fairshareapi.expenses.objections.dto.ObjectionAnswerRequest
import com.devspace.fairshareapi.expenses.objections.dto.ObjectionRequest
import com.devspace.fairshareapi.expenses.objections.repository.ExpenseObjectionRepository
import com.devspace.fairshareapi.expenses.repository.ExpensePayerRepository
import com.devspace.fairshareapi.expenses.repository.ExpenseRepository
import com.devspace.fairshareapi.expenses.repository.ExpenseSplitRepository
import com.devspace.fairshareapi.groups.service.GroupService
import com.devspace.fairshareapi.notifications.domain.NotificationType
import com.devspace.fairshareapi.notifications.domain.ResourceType
import com.devspace.fairshareapi.notifications.service.NotificationMessage
import com.devspace.fairshareapi.notifications.service.NotificationService
import com.devspace.fairshareapi.notifications.service.NotificationTexts
import com.devspace.fairshareapi.shared.exception.EditConflictException
import com.devspace.fairshareapi.shared.exception.ExpenseNotFoundException
import com.devspace.fairshareapi.shared.exception.InvalidStateTransitionException
import com.devspace.fairshareapi.shared.exception.ObjectionNotFoundException
import com.devspace.fairshareapi.shared.exception.UnauthorizedException
import com.devspace.fairshareapi.shared.idempotency.IdempotentResult
import com.devspace.fairshareapi.users.domain.User
import com.devspace.fairshareapi.users.service.UserService
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.util.UUID

/**
 * Objecting to an expense, and sorting it out. Each change takes the group's lock before it reads anything, and
 * repeating one that was saved, such as a retry whose first answer was lost, changes nothing and tells nobody.
 */
@Service
class ObjectionService(
    private val expenseRepository: ExpenseRepository,
    private val expensePayerRepository: ExpensePayerRepository,
    private val expenseSplitRepository: ExpenseSplitRepository,
    private val objectionRepository: ExpenseObjectionRepository,
    private val rules: ObjectionRules,
    private val holdService: ExpenseHoldService,
    private val expenseDetails: ExpenseDetails,
    private val groupService: GroupService,
    private val userService: UserService,
    private val auditLogService: AuditLogService,
    private val notificationService: NotificationService,
) {
    /** An expense as it is under the group's lock, with everything a change to its objections needs. */
    private class Locked(
        val caller: User,
        val expense: Expense,
        val payers: List<ExpensePayer>,
        val splits: List<ExpenseSplit>,
        val objections: List<ExpenseObjection>,
    )

    @Transactional
    fun objectTo(
        groupId: UUID,
        expenseId: UUID,
        request: ObjectionRequest,
    ): IdempotentResult<ExpenseDetailDTO> {
        val reason = request.reason!!.trim()
        val locked = lock(groupId, expenseId)
        val expense = locked.expense
        val caller = locked.caller

        // Before the version, as the expense may have been edited since the first request was saved
        if (locked.objections.any { it.isOpen && it.user.id == caller.id && it.reason == reason }) {
            return IdempotentResult(details(locked), replayed = true)
        }
        // Before any other check, as an outdated view can fail those for reasons the person can't see yet
        if (request.version != expense.version) throw EditConflictException("expense", "objecting to")
        rules.refusalToObject(expense, locked.payers, locked.splits, locked.objections, caller.id)?.let { throw it }

        val objection = objectionRepository.saveAndFlush(ExpenseObjection(expense, caller, reason, Instant.now()))
        workOutAgain(locked, locked.objections + objection)
        audit(locked, objection, AuditAction.EXPENSE_OBJECTED, "reason" to reason)
        notify(
            locked.otherSide(),
            caller.id,
            expense,
            NotificationType.EXPENSE_OBJECTED,
            NotificationTexts.expenseObjected(caller.id, expense.title, reason),
        )
        return IdempotentResult(details(locked), replayed = false)
    }

    /** Whoever added the expense or paid it answers an objection, once. */
    @Transactional
    fun answer(
        groupId: UUID,
        expenseId: UUID,
        objectionId: UUID,
        request: ObjectionAnswerRequest,
    ): ExpenseDetailDTO {
        val answer = request.answer!!.trim()
        val locked = lock(groupId, expenseId)
        val objection = locked.objection(objectionId)
        val caller = locked.caller
        if (!rules.isOtherSide(objection, locked.expense, locked.payers, caller.id)) {
            throw UnauthorizedException("Only the person who added this expense or someone else who paid it can answer an objection.")
        }
        if (objection.answeredBy?.id == caller.id && objection.answer == answer) return details(locked)
        requireOpen(objection)
        if (!rules.canAnswer(objection, locked.expense, locked.payers, caller.id)) {
            throw InvalidStateTransitionException("This objection was already answered.")
        }

        objection.answer(answer, caller, Instant.now())
        objectionRepository.saveAndFlush(objection)
        audit(locked, objection, AuditAction.EXPENSE_OBJECTION_ANSWERED, "answer" to answer)
        notify(
            listOf(objection.user.id),
            caller.id,
            locked.expense,
            NotificationType.EXPENSE_OBJECTION_ANSWERED,
            NotificationTexts.objectionAnswered(caller.id, locked.expense.title, answer),
        )
        return details(locked)
    }

    /** The person who objected says that the expense is right after all, which ends their objection. */
    @Transactional
    fun accept(
        groupId: UUID,
        expenseId: UUID,
        objectionId: UUID,
    ): ExpenseDetailDTO {
        val locked = lock(groupId, expenseId)
        val objection = locked.ownObjection(objectionId)
        if (objection.status == ObjectionStatus.ACCEPTED) return details(locked)
        requireOpen(objection)

        objection.end(ObjectionEnd.ACCEPTED, Instant.now())
        objectionRepository.saveAndFlush(objection)
        workOutAgain(locked, locked.objections)
        audit(locked, objection, AuditAction.EXPENSE_OBJECTION_ACCEPTED)
        notify(
            locked.otherSide(),
            locked.caller.id,
            locked.expense,
            NotificationType.EXPENSE_OBJECTION_ENDED,
            NotificationTexts.objectionAccepted(locked.caller.id, locked.expense.title),
        )
        return details(locked)
    }

    /** After an answer, the person who objected says that it still isn't right. What is on hold stays on hold. */
    @Transactional
    fun insist(
        groupId: UUID,
        expenseId: UUID,
        objectionId: UUID,
    ): ExpenseDetailDTO {
        val locked = lock(groupId, expenseId)
        val objection = locked.ownObjection(objectionId)
        if (objection.status == ObjectionStatus.INSISTED) return details(locked)
        requireOpen(objection)
        if (!rules.canInsist(objection, locked.caller.id)) {
            throw InvalidStateTransitionException("Nobody has answered your objection yet.")
        }

        objection.insist(Instant.now())
        objectionRepository.saveAndFlush(objection)
        audit(locked, objection, AuditAction.EXPENSE_OBJECTION_INSISTED)
        notify(
            locked.otherSide(),
            locked.caller.id,
            locked.expense,
            NotificationType.EXPENSE_OBJECTION_INSISTED,
            NotificationTexts.objectionInsisted(locked.caller.id, locked.expense.title),
        )
        return details(locked)
    }

    /** The expense's open objections; for a change made under the group's lock. */
    fun findOpen(expenseId: UUID): List<ExpenseObjection> = objectionRepository.findAllWithPeopleByExpenseId(expenseId).filter { it.isOpen }

    /**
     * Ends [objections] because [editor] changed the expense for the people who made them, telling them and, once,
     * [otherSide]: whoever added the expense and the payers it had. The caller works out what is on hold.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun endAfterEdit(
        objections: List<ExpenseObjection>,
        expense: Expense,
        otherSide: Collection<UUID>,
        editor: User,
        at: Instant,
    ) {
        if (objections.isEmpty()) return
        objections.forEach {
            it.end(ObjectionEnd.EXPENSE_CHANGED, at)
            objectionRepository.save(it)
            audit(expense, it, AuditAction.EXPENSE_OBJECTION_ENDED, "personId" to it.user.id)
        }
        val people = objections.map { it.user.id }.toSet()
        val type = NotificationType.EXPENSE_OBJECTION_ENDED
        notify(people, editor.id, expense, type, NotificationTexts.ownObjectionEnded(editor.id, expense.title))
        notify(otherSide.toSet() - people, editor.id, expense, type, NotificationTexts.objectionEnded(editor.id, expense.title))
    }

    private fun lock(
        groupId: UUID,
        expenseId: UUID,
    ): Locked {
        val callerId = userService.getAuthenticatedUserId()
        groupService.internalGetActiveRole(groupId, callerId) ?: throw noAccess()

        val group = groupService.internalLockGroup(groupId)
        val caller = groupService.internalGetActiveMember(groupId, callerId) ?: throw noAccess()
        val expense = expenseRepository.findByIdAndGroupId(expenseId, groupId) ?: throw ExpenseNotFoundException(expenseId)
        group.requireNotArchived()
        return Locked(
            caller.user,
            expense,
            expensePayerRepository.findAllWithUserByExpenseId(expenseId),
            expenseSplitRepository.findAllWithUserByExpenseId(expenseId),
            objectionRepository.findAllWithPeopleByExpenseId(expenseId),
        )
    }

    private fun Locked.objection(id: UUID) = objections.find { it.id == id } ?: throw ObjectionNotFoundException(id)

    private fun Locked.ownObjection(id: UUID): ExpenseObjection {
        val objection = objection(id)
        if (objection.user.id != caller.id) throw UnauthorizedException("Only the person who objected can do this.")
        return objection
    }

    private fun Locked.otherSide(): List<UUID> = payers.map { it.user.id } + expense.createdBy.id

    private fun requireOpen(objection: ExpenseObjection) {
        when (objection.endReason) {
            null -> return

            ObjectionEnd.ACCEPTED -> throw InvalidStateTransitionException(
                "This objection has ended: the person said the expense is right.",
            )

            ObjectionEnd.EXPENSE_CHANGED -> throw InvalidStateTransitionException("This objection has ended: the expense was changed.")
        }
    }

    private fun workOutAgain(
        locked: Locked,
        objections: List<ExpenseObjection>,
    ) = holdService.workOutAgain(
        locked.expense.group.id,
        locked.payers,
        locked.splits,
        objections.filter { it.isOpen }.map { it.user.id }.toSet(),
    )

    private fun details(locked: Locked) = expenseDetails.of(locked.expense, locked.payers, locked.splits, locked.caller.id)

    private fun audit(
        locked: Locked,
        objection: ExpenseObjection,
        action: AuditAction,
        vararg more: Pair<String, Any?>,
    ) = audit(locked.expense, objection, action, "personId" to objection.user.id, "onHold" to locked.payers.sumOf { it.onHold }, *more)

    private fun audit(
        expense: Expense,
        objection: ExpenseObjection,
        action: AuditAction,
        vararg more: Pair<String, Any?>,
    ) = auditLogService.log(
        groupId = expense.group.id,
        action = action,
        resourceType = AuditResourceType.EXPENSE,
        resourceId = expense.id,
        beforeState = null,
        afterState = mapOf("title" to expense.title, "objectionId" to objection.id, *more),
    )

    /** Tells those of [userIds] who are still in the group, but not [actorId], who did it. */
    private fun notify(
        userIds: Collection<UUID>,
        actorId: UUID,
        expense: Expense,
        type: NotificationType,
        message: NotificationMessage,
    ) {
        val active = groupService.internalGetActiveGroupMembers(expense.group.id).map { it.user.id }.toSet()
        notificationService.notify(
            userIds = userIds.filter { it in active && it != actorId },
            type = type,
            message = message,
            groupId = expense.group.id,
            resourceType = ResourceType.EXPENSE,
            resourceId = expense.id,
        )
    }

    private fun noAccess() = UnauthorizedException("You do not have access to this group.")
}
