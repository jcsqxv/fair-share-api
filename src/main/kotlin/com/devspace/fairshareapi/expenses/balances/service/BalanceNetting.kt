package com.devspace.fairshareapi.expenses.balances.service

import java.util.UUID

/** [debtorId] owes [creditorId] [amount] minor units of the group's currency; [amount] is always positive. */
data class PairBalance(
    val debtorId: UUID,
    val creditorId: UUID,
    val amount: Long,
)

/** Turns everything one person owes another, in either direction, into at most one debt per pair. */
object BalanceNetting {
    fun net(owed: List<PairBalance>): List<PairBalance> {
        // Per unordered pair (low, high): positive means low owes high
        val totals = mutableMapOf<Pair<UUID, UUID>, Long>()
        owed.filter { it.debtorId != it.creditorId }.forEach {
            if (it.debtorId < it.creditorId) {
                totals.merge(it.debtorId to it.creditorId, it.amount, Math::addExact)
            } else {
                totals.merge(it.creditorId to it.debtorId, -it.amount, Math::addExact)
            }
        }
        return totals
            .mapNotNull { (pair, amount) ->
                when {
                    amount > 0 -> PairBalance(pair.first, pair.second, amount)
                    amount < 0 -> PairBalance(pair.second, pair.first, -amount)
                    else -> null
                }
            }.sortedWith(compareBy({ it.debtorId }, { it.creditorId }))
    }
}
