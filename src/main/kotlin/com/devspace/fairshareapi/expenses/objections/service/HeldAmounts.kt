package com.devspace.fairshareapi.expenses.objections.service

import java.math.BigInteger
import java.util.UUID

/** What one person paid or their share, and how much of it is on hold. */
data class HeldPart(
    val userId: UUID,
    val amount: Long,
    val onHold: Long,
)

/** How much of what each person paid, and of each share, is on hold. The two always add up to the same. */
data class OnHold(
    val paid: Map<UUID, Long>,
    val shares: Map<UUID, Long>,
)

/**
 * What is on hold in one expense, in the group's currency:
 * - when a payer objects, all of it;
 * - otherwise the share of each person who objects, which the payers are owed less, in proportion to what each paid.
 *
 * Someone who has left the group went with a zero balance and can no longer settle. Whatever of theirs was on hold
 * then stays on hold, also once the objection ends, and nothing more is put on hold for them; the payers still in the
 * group take that part. If they were a payer, as much of the shares that were on hold stays on hold as well.
 */
object HeldAmounts {
    /** [paid] and [shares] with what is on hold in them until now; [gone] are the people who have left. */
    fun workOut(
        paid: List<HeldPart>,
        shares: List<HeldPart>,
        objectors: Set<UUID>,
        gone: Set<UUID>,
    ): OnHold {
        if (paid.any { it.userId in objectors }) {
            return OnHold(paid.associate { it.userId to it.amount }, shares.associate { it.userId to it.amount })
        }
        // Leaving those who left alone can be impossible, as when only they paid; the caller checks for that
        return keeping(gone, paid, shares, objectors) ?: checkNotNull(keeping(emptySet(), paid, shares, objectors))
    }

    /** The people among [people] for whom [after] counts for more or less in their balance than now. */
    fun affected(
        people: Set<UUID>,
        paid: List<HeldPart>,
        shares: List<HeldPart>,
        after: OnHold,
    ): Set<UUID> {
        val change = mutableMapOf<UUID, Long>()
        paid.forEach { change.merge(it.userId, it.onHold - after.paid.getValue(it.userId), Long::plus) }
        shares.forEach { change.merge(it.userId, after.shares.getValue(it.userId) - it.onHold, Long::plus) }
        return people.filterTo(mutableSetOf()) { (change[it] ?: 0L) != 0L }
    }

    private fun keeping(
        gone: Set<UUID>,
        paid: List<HeldPart>,
        shares: List<HeldPart>,
        objectors: Set<UUID>,
    ): OnHold? {
        // On hold on both sides cancels out for a person, so only the difference has to stay
        val paidBefore = paid.associate { it.userId to it.onHold }
        val shareBefore = shares.associate { it.userId to it.onHold }

        fun onBothSides(id: UUID) = minOf(paidBefore[id] ?: 0L, shareBefore[id] ?: 0L)
        val keptPaid = paid.filter { it.userId in gone }.associate { it.userId to it.onHold - onBothSides(it.userId) }

        val heldShares =
            shares
                .associate {
                    it.userId to
                        when (it.userId) {
                            in gone -> it.onHold - onBothSides(it.userId)
                            in objectors -> it.amount
                            else -> 0L
                        }
                }.toMutableMap()

        // A payer who left keeps more on hold than the objections call for: so do the shares that were on hold
        val missing = keptPaid.values.sum() - heldShares.values.sum()
        if (missing > 0) {
            val room =
                shares
                    .filter { it.userId !in gone && it.userId !in objectors }
                    .associate { it.userId to minOf(it.onHold, it.amount) }
            if (room.values.sum() < missing) return null
            divide(missing, room).forEach { (id, units) -> heldShares.merge(id, units, Long::plus) }
        }

        val forTheOthers = heldShares.values.sum() - keptPaid.values.sum()
        val others = paid.filter { it.userId !in gone }.associate { it.userId to it.amount }
        if (others.values.sum() < forTheOthers) return null
        return OnHold(keptPaid + divide(forTheOthers, others), heldShares)
    }

    /**
     * [total] divided in proportion to [weights], which add up to at least as much, so nobody gets more than their
     * weight. Each part is rounded down, then the units left go one each to those who lost the most in rounding, ties by id.
     */
    private fun divide(
        total: Long,
        weights: Map<UUID, Long>,
    ): Map<UUID, Long> {
        if (total == 0L) return weights.mapValues { 0L }
        val sum = BigInteger.valueOf(weights.values.sum())
        // Products of two amounts up to 10^12 overflow a Long
        val exact = weights.mapValues { BigInteger.valueOf(total).multiply(BigInteger.valueOf(it.value)).divideAndRemainder(sum) }
        val parts = exact.mapValues { it.value[0].toLong() }.toMutableMap()
        val left = (total - parts.values.sum()).toInt()
        exact.entries
            .sortedWith(compareByDescending<Map.Entry<UUID, Array<BigInteger>>> { it.value[1] }.thenBy { it.key })
            .take(left)
            .forEach { parts.merge(it.key, 1L, Long::plus) }
        return parts
    }
}
