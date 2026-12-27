package com.devspace.fairshareapi.settlements.service

/** The most one person can pay another in a new settlement. */
object SettlementLimit {
    /**
     * The smaller of what the payer owes the group and what the recipient is owed, both net, less what is
     * already pending: the payer's outgoing settlements and the recipient's incoming ones. Net, not
     * pairwise, so any payment in the simplified plan fits, even between two people with no direct debt.
     */
    fun of(
        payerBalance: Long,
        recipientBalance: Long,
        pendingFromPayer: Long,
        pendingToRecipient: Long,
    ): Long {
        val payerOwes = maxOf(-payerBalance, 0L) - pendingFromPayer
        val recipientIsOwed = maxOf(recipientBalance, 0L) - pendingToRecipient
        return maxOf(minOf(payerOwes, recipientIsOwed), 0L)
    }
}
