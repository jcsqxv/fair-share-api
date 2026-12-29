package com.devspace.fairshareapi.expenses.objections.service

import com.devspace.fairshareapi.expenses.domain.ExpensePayer
import com.devspace.fairshareapi.expenses.domain.ExpenseSplit
import com.devspace.fairshareapi.expenses.objections.repository.ExpenseObjectionRepository
import com.devspace.fairshareapi.expenses.repository.ExpensePayerRepository
import com.devspace.fairshareapi.expenses.repository.ExpenseSplitRepository
import com.devspace.fairshareapi.groups.domain.MemberStatus
import com.devspace.fairshareapi.groups.repository.GroupMemberRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * Keeps what is on hold in an expense next to its shares and payers' amounts, where every balance subtracts it.
 * Whoever changes it holds the group's lock.
 */
@Service
class ExpenseHoldService(
    private val objectionRepository: ExpenseObjectionRepository,
    private val expensePayerRepository: ExpensePayerRepository,
    private val expenseSplitRepository: ExpenseSplitRepository,
    private val groupMemberRepository: GroupMemberRepository,
) {
    /** The people in the expense who aren't in the group any more. */
    fun gone(
        groupId: UUID,
        payers: List<ExpensePayer>,
        splits: List<ExpenseSplit>,
    ): Set<UUID> = people(payers, splits) - groupMemberRepository.findUserIdsByGroupIdAndStatus(groupId, MemberStatus.ACTIVE)

    /** Works it out for [objectors], the people whose objections are open, and stores it. */
    @Transactional(propagation = Propagation.MANDATORY)
    fun workOutAgain(
        groupId: UUID,
        payers: List<ExpensePayer>,
        splits: List<ExpenseSplit>,
        objectors: Set<UUID>,
    ) {
        val paid = payers.paidParts()
        val shares = splits.shareParts()
        val gone = gone(groupId, payers, splits)
        val onHold = HeldAmounts.workOut(paid, shares, objectors, gone)
        check(HeldAmounts.affected(gone, paid, shares, onHold).isEmpty()) { "What is on hold can't change for someone who left." }

        payers.forEach { it.onHold = onHold.paid.getValue(it.user.id) }
        splits.forEach { it.onHold = onHold.shares.getValue(it.user.id) }
        expensePayerRepository.saveAllAndFlush(payers)
        expenseSplitRepository.saveAllAndFlush(splits)
    }

    /**
     * Someone who is back in the group can settle again, so what stayed on hold only because they had left counts
     * from now on. What an open objection holds stays on hold.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun workOutAfterReturn(
        groupId: UUID,
        userId: UUID,
    ) {
        expensePayerRepository.findExpenseIdsOnHoldFor(groupId, userId).forEach { expenseId ->
            workOutAgain(
                groupId,
                expensePayerRepository.findAllWithUserByExpenseId(expenseId),
                expenseSplitRepository.findAllWithUserByExpenseId(expenseId),
                objectionRepository
                    .findAllWithPeopleByExpenseId(expenseId)
                    .filter { it.isOpen }
                    .map { it.user.id }
                    .toSet(),
            )
        }
    }
}

fun List<ExpensePayer>.paidParts() = map { HeldPart(it.user.id, it.amount, it.onHold) }

fun List<ExpenseSplit>.shareParts() = map { HeldPart(it.user.id, it.amount, it.onHold) }

fun people(
    payers: List<ExpensePayer>,
    splits: List<ExpenseSplit>,
): Set<UUID> = (payers.map { it.user.id } + splits.map { it.user.id }).toSet()
