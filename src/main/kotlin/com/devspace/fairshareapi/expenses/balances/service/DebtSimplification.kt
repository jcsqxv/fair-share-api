package com.devspace.fairshareapi.expenses.balances.service

import java.util.PriorityQueue
import java.util.UUID

/** [payerId] pays [recipientId] [amount] minor units of the group's currency; [amount] is always positive. */
data class SimplifiedPayment(
    val payerId: UUID,
    val recipientId: UUID,
    val amount: Long,
)

/**
 * A short list of payments that clears every balance in a group (FS-030). Payments need not follow who
 * originally owed whom: only each person's net balance matters. Finding the true fewest is NP-hard, so
 * this uses a greedy method that needs at most one payment fewer than the people with a non-zero balance.
 */
object DebtSimplification {
    /**
     * [balances]: each person's net balance, positive when owed. They must add up to zero. Ties are broken
     * by user id, so the same balances always give the same payments in the same order.
     */
    fun simplify(balances: Map<UUID, Long>): List<SimplifiedPayment> {
        require(balances.values.fold(0L, Math::addExact) == 0L) { "A group's balances must add up to zero." }

        val payments = mutableListOf<SimplifiedPayment>()
        val debtors = balances.filterValues { it < 0 }.toSortedMap().mapValues { -it.value }

        // Someone owing exactly what another is owed pays them directly: one payment clears two people,
        // which the largest-first step below can miss (owing 600 and 400, owed 400, 300 and 300)
        val creditorsByAmount = sortedMapOf<Long, ArrayDeque<UUID>>()
        balances.filterValues { it > 0 }.toSortedMap().forEach { (id, owed) ->
            creditorsByAmount.getOrPut(owed) { ArrayDeque() }.addLast(id)
        }
        val leftDebtors = mutableListOf<Pair<UUID, Long>>()
        debtors.forEach { (id, owes) ->
            val match = creditorsByAmount[owes]?.removeFirstOrNull()
            if (match != null) payments += SimplifiedPayment(id, match, owes) else leftDebtors += id to owes
        }

        // Then the largest debtor pays the largest creditor until everyone is clear; each payment clears
        // at least one of the two, and the last clears both
        val largestFirst = compareByDescending<Pair<UUID, Long>> { it.second }.thenBy { it.first }
        val owing = PriorityQueue(largestFirst).apply { addAll(leftDebtors) }
        val owed =
            PriorityQueue(largestFirst).apply {
                creditorsByAmount.forEach { (amount, ids) -> ids.forEach { add(it to amount) } }
            }
        while (owing.isNotEmpty() && owed.isNotEmpty()) {
            val (debtor, owes) = owing.poll()
            val (creditor, isOwed) = owed.poll()
            val amount = minOf(owes, isOwed)
            payments += SimplifiedPayment(debtor, creditor, amount)
            if (owes > amount) owing.add(debtor to owes - amount)
            if (isOwed > amount) owed.add(creditor to isOwed - amount)
        }
        return payments
    }
}
