package com.devspace.fairshareapi.expenses.balances.service

import com.devspace.fairshareapi.expenses.balances.dto.BalanceSummaryDTO
import com.devspace.fairshareapi.expenses.balances.dto.BalanceTotalsDTO
import com.devspace.fairshareapi.expenses.balances.dto.BilateralBalanceDTO
import com.devspace.fairshareapi.expenses.balances.dto.ExpenseOnHoldDTO
import com.devspace.fairshareapi.expenses.balances.dto.MemberTotalsDTO
import com.devspace.fairshareapi.expenses.balances.dto.ObjectorDTO
import com.devspace.fairshareapi.expenses.balances.dto.RawBalanceDTO
import com.devspace.fairshareapi.expenses.balances.dto.SimplifiedPaymentDTO
import com.devspace.fairshareapi.groups.domain.MemberStatus
import com.devspace.fairshareapi.groups.repository.GroupStanding
import com.devspace.fairshareapi.groups.service.GroupService
import com.devspace.fairshareapi.shared.exception.BusinessRuleException
import com.devspace.fairshareapi.shared.exception.MemberNotFoundException
import com.devspace.fairshareapi.shared.exception.UnauthorizedException
import com.devspace.fairshareapi.users.repository.UserRepository
import com.devspace.fairshareapi.users.service.UserService
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * Balances as members see them. Kept apart from [BalanceService], which [GroupService] uses to
 * block leaving while money is owed, so the two services don't depend on each other.
 */
@Service
class GroupBalanceService(
    private val balanceService: BalanceService,
    private val groupService: GroupService,
    private val userService: UserService,
    private val userRepository: UserRepository,
) {
    // REPEATABLE READ: the totals, the debts and the payments all come from one snapshot
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun getSummary(groupId: UUID): BalanceSummaryDTO {
        val callerId = userService.getAuthenticatedUserId()
        val currency = requireStanding(groupId, callerId).currency
        val (balances, debts) = balanceService.deriveGroupBalances(groupId)
        val payments = DebtSimplification.simplify(balances)
        val onHold = balanceService.findOnHold(groupId, callerId)

        val names =
            displayNames(
                debts.flatMap { listOf(it.debtorId, it.creditorId) } +
                    payments.flatMap { listOf(it.payerId, it.recipientId) } +
                    onHold.flatMap { it.objectors },
            )
        val callerBalance = balances[callerId] ?: 0L
        return BalanceSummaryDTO(
            groupId = groupId,
            currency = currency,
            totalOwed = maxOf(callerBalance, 0L),
            totalOwing = maxOf(-callerBalance, 0L),
            raw =
                debts.map {
                    RawBalanceDTO(
                        it.debtorId,
                        names.getValue(it.debtorId),
                        it.creditorId,
                        names.getValue(it.creditorId),
                        it.amount,
                    )
                },
            simplified =
                payments.map {
                    SimplifiedPaymentDTO(it.payerId, names.getValue(it.payerId), it.recipientId, names.getValue(it.recipientId), it.amount)
                },
            onHold =
                onHold.map { expense ->
                    ExpenseOnHoldDTO(
                        expenseId = expense.id,
                        title = expense.title,
                        expenseDate = expense.expenseDate,
                        amount = expense.amount,
                        yourPaid = expense.yourPaid,
                        yourShare = expense.yourShare,
                        objectedBy = expense.objectors.map { ObjectorDTO(it, names.getValue(it)) },
                    )
                },
        )
    }

    // REPEATABLE READ: the members and their figures come from one snapshot
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun getTotals(groupId: UUID): BalanceTotalsDTO {
        val currency = requireStanding(groupId, userService.getAuthenticatedUserId()).currency
        val totals = balanceService.deriveTotals(groupId)
        return BalanceTotalsDTO(
            groupId = groupId,
            currency = currency,
            members =
                groupService.getGroupMembers(groupId).mapNotNull { member ->
                    val figures = totals[member.userId] ?: NOTHING
                    if (member.status != MemberStatus.ACTIVE && figures == NOTHING) return@mapNotNull null
                    MemberTotalsDTO(
                        userId = member.userId,
                        displayName = member.displayName,
                        avatarUrl = member.avatarUrl,
                        status = member.status,
                        paid = figures.paid,
                        share = figures.share,
                        sent = figures.sent,
                        received = figures.received,
                        balance = figures.balance,
                        paidOnHold = figures.paidOnHold,
                        shareOnHold = figures.shareOnHold,
                    )
                },
        )
    }

    // REPEATABLE READ: expenses and settlements are read in two queries that must see the same snapshot
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun getBalanceWith(
        groupId: UUID,
        userId: UUID,
    ): BilateralBalanceDTO {
        val callerId = userService.getAuthenticatedUserId()
        val currency = requireStanding(groupId, callerId).currency
        if (userId == callerId) throw BusinessRuleException("Choose another member to see your balance with them.")
        // Former members still count: their pairwise debts can outlast a zero balance
        if (!groupService.internalHasBeenMember(groupId, userId)) throw MemberNotFoundException(userId)

        val amount =
            balanceService.deriveRawBilateralBalances(groupId).sumOf {
                when {
                    it.debtorId == callerId && it.creditorId == userId -> it.amount
                    it.debtorId == userId && it.creditorId == callerId -> -it.amount
                    else -> 0L
                }
            }
        return BilateralBalanceDTO(callerId, userId, amount, currency)
    }

    private fun requireStanding(
        groupId: UUID,
        callerId: UUID,
    ): GroupStanding =
        groupService.internalGetStanding(groupId, callerId)
            ?: throw UnauthorizedException("You do not have access to view this group.")

    private fun displayNames(ids: List<UUID>): Map<UUID, String> =
        if (ids.isEmpty()) emptyMap() else userRepository.findAllById(ids.toSet()).associate { it.id to it.displayName }

    private companion object {
        val NOTHING = PersonTotals(paid = 0, share = 0, sent = 0, received = 0)
    }
}
