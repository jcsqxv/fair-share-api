package com.devspace.fairshareapi.todo.service

import com.devspace.fairshareapi.expenses.balances.service.BalanceService
import com.devspace.fairshareapi.expenses.balances.service.PersonTotals
import com.devspace.fairshareapi.settlements.service.SettlementLimit
import com.devspace.fairshareapi.todo.dto.ToDoDTO
import com.devspace.fairshareapi.todo.repository.DisputedPayment
import com.devspace.fairshareapi.todo.repository.ToDoQueries
import com.devspace.fairshareapi.users.service.UserService
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * What waits for the caller across their groups. Worked out from settlements and join requests rather than
 * notifications, because reading a notification doesn't settle anything.
 */
@Service
class ToDoService(
    private val toDoQueries: ToDoQueries,
    private val balanceService: BalanceService,
    private val userService: UserService,
) {
    // REPEATABLE READ: the payments and the balances they are checked against come from one snapshot
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun getMine(): List<ToDoDTO> {
        val userId = userService.getAuthenticatedUserId()
        val toAnswer = toDoQueries.findToAnswer(userId, LIMIT)
        return (toAnswer + disputedAndStillOwed(userId)).sortedByDescending { it.happenedAt }.take(LIMIT)
    }

    /** A disputed payment waits only while a new one to the same person would be accepted. */
    private fun disputedAndStillOwed(userId: UUID): List<ToDoDTO> {
        val disputed = toDoQueries.findDisputed(userId)
        val totals = balanceService.deriveTotals(disputed.map { it.entry.groupId }.toSet())
        return disputed.filter { canPayAgain(it, userId, totals[it.entry.groupId].orEmpty()) }.map { it.entry }
    }

    private fun canPayAgain(
        payment: DisputedPayment,
        payerId: UUID,
        totals: Map<UUID, PersonTotals>,
    ): Boolean =
        SettlementLimit.of(
            payerBalance = totals[payerId]?.balance ?: 0L,
            recipientBalance = totals[payment.entry.person.id]?.balance ?: 0L,
            pendingFromPayer = payment.pendingFromPayer,
            pendingToRecipient = payment.pendingToRecipient,
        ) > 0

    private companion object {
        const val LIMIT = 100
    }
}
