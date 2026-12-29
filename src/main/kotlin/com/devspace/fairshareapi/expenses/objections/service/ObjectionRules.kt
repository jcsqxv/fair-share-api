package com.devspace.fairshareapi.expenses.objections.service

import com.devspace.fairshareapi.expenses.domain.Expense
import com.devspace.fairshareapi.expenses.domain.ExpensePayer
import com.devspace.fairshareapi.expenses.domain.ExpenseSplit
import com.devspace.fairshareapi.expenses.objections.domain.ExpenseObjection
import com.devspace.fairshareapi.expenses.objections.domain.ObjectionEnd
import com.devspace.fairshareapi.expenses.objections.domain.ObjectionStatus
import com.devspace.fairshareapi.groups.repository.GroupMemberRepository
import com.devspace.fairshareapi.shared.exception.AlreadySettledUpException
import com.devspace.fairshareapi.shared.exception.FormerMemberBalanceException
import com.devspace.fairshareapi.shared.exception.InvalidStateTransitionException
import com.devspace.fairshareapi.shared.exception.UnauthorizedException
import org.springframework.stereotype.Component
import java.util.UUID

/**
 * Who may do what about an objection. Both the changes and what the details of an expense say the caller may do go by
 * these, so the two can't disagree. They assume an active member, an open group and an expense that isn't deleted.
 */
@Component
class ObjectionRules(
    private val groupMemberRepository: GroupMemberRepository,
    private val holdService: ExpenseHoldService,
) {
    /** Why [userId] can't object now, or null when they can. */
    fun refusalToObject(
        expense: Expense,
        payers: List<ExpensePayer>,
        splits: List<ExpenseSplit>,
        objections: List<ExpenseObjection>,
        userId: UUID,
    ): RuntimeException? {
        if (expense.createdBy.id == userId) {
            return UnauthorizedException("You added this expense, so edit it instead of objecting to it.")
        }
        if (userId !in people(payers, splits)) {
            return UnauthorizedException("Only someone who shares in this expense or paid it can object to it.")
        }
        val own = objections.filter { it.user.id == userId }
        if (own.any { it.isOpen }) return InvalidStateTransitionException("You have already objected to this expense.")

        // The person's rows both have the time it last changed for them
        val changedAt =
            (payers.filter { it.user.id == userId }.map { it.changedAt } + splits.filter { it.user.id == userId }.map { it.changedAt })
                .filterNotNull()
                .maxOrNull() ?: expense.createdAt
        if (own.any { it.endReason == ObjectionEnd.ACCEPTED && it.endedAt!! > changedAt }) {
            return InvalidStateTransitionException("You said this expense is right. You can object again if it changes for you.")
        }
        val settledUpAt = groupMemberRepository.findSettledUpAt(expense.group.id, userId)
        if (settledUpAt != null && settledUpAt > changedAt) return AlreadySettledUpException()

        val gone = holdService.gone(expense.group.id, payers, splits)
        if (gone.isEmpty()) return null
        val paid = payers.paidParts()
        val shares = splits.shareParts()
        val objectors = objections.filter { it.isOpen }.map { it.user.id }.toSet() + userId
        val affected = HeldAmounts.affected(gone, paid, shares, HeldAmounts.workOut(paid, shares, objectors, gone))
        if (affected.isEmpty()) return null
        val names = (payers.map { it.user } + splits.map { it.user }).associate { it.id to it.displayName }
        return FormerMemberBalanceException(affected.map(names::getValue).sorted(), "You can't object to this expense")
    }

    /** Whoever added the expense or paid it, but not to their own objection. */
    fun isOtherSide(
        objection: ExpenseObjection,
        expense: Expense,
        payers: List<ExpensePayer>,
        userId: UUID,
    ): Boolean = objection.user.id != userId && (expense.createdBy.id == userId || payers.any { it.user.id == userId })

    fun canAnswer(
        objection: ExpenseObjection,
        expense: Expense,
        payers: List<ExpensePayer>,
        userId: UUID,
    ): Boolean = objection.status == ObjectionStatus.OPEN && isOtherSide(objection, expense, payers, userId)

    fun canAccept(
        objection: ExpenseObjection,
        userId: UUID,
    ): Boolean = objection.isOpen && objection.user.id == userId

    fun canInsist(
        objection: ExpenseObjection,
        userId: UUID,
    ): Boolean = objection.status == ObjectionStatus.ANSWERED && objection.user.id == userId
}
