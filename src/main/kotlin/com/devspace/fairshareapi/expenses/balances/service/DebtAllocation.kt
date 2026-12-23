package com.devspace.fairshareapi.expenses.balances.service

import java.math.BigInteger
import java.util.UUID

/**
 * Who owes whom within one expense (FS-066). Each person's net is what they paid minus their share.
 * Everyone who is short owes everyone who is over, in proportion: what the debtor is short times what
 * the creditor is over, divided by the expense's total overpaid. With one payer this is simply each
 * participant owing the payer their share.
 */
object DebtAllocation {
    fun allocate(nets: Map<UUID, Long>): List<PairBalance> {
        val creditors =
            nets
                .filterValues { it > 0 }
                .toSortedMap()
                .entries
                .toList()
        val debtors =
            nets
                .filterValues { it < 0 }
                .toSortedMap()
                .entries
                .map { it.key to -it.value }
        val total = creditors.sumOf { it.value }
        require(total == debtors.sumOf { it.second }) { "An expense's payments and shares must balance." }
        if (total == 0L) return emptyList()

        // Each amount rounded down; products of two amounts up to 10^12 overflow a Long
        val owed =
            debtors.map { (_, short) ->
                creditors
                    .map { (_, over) ->
                        BigInteger
                            .valueOf(short)
                            .multiply(BigInteger.valueOf(over))
                            .divide(BigInteger.valueOf(total))
                            .toLong()
                    }.toLongArray()
            }

        // Rounding down leaves less than one unit per creditor for each debtor, and less than one per
        // debtor for each creditor. Hand those out in a fixed order so every person's total is exact.
        val debtorLeft = debtors.mapIndexed { d, (_, short) -> short - owed[d].sum() }.toLongArray()
        val creditorLeft = creditors.mapIndexed { c, (_, over) -> over - owed.sumOf { it[c] } }.toLongArray()
        var d = 0
        var c = 0
        while (d < debtors.size && c < creditors.size) {
            val units = minOf(debtorLeft[d], creditorLeft[c])
            owed[d][c] += units
            debtorLeft[d] -= units
            creditorLeft[c] -= units
            if (debtorLeft[d] == 0L) d++
            if (creditorLeft[c] == 0L) c++
        }

        return debtors.flatMapIndexed { di, (debtor, _) ->
            creditors.mapIndexedNotNull { ci, (creditor, _) ->
                owed[di][ci].takeIf { it > 0 }?.let { PairBalance(debtor, creditor, it) }
            }
        }
    }
}
