package com.devspace.fairshareapi.settlements.domain

import java.util.UUID

/** What the two people of a payment can do with it while it is open: who, and in which statuses. */
enum class SettlementStep(
    val byPayer: Boolean,
    private vararg val from: SettlementStatus,
) {
    CONFIRM(byPayer = false, SettlementStatus.PENDING, SettlementStatus.DISPUTED),
    DISPUTE(byPayer = false, SettlementStatus.PENDING),
    SEND_PROOF(byPayer = true, SettlementStatus.DISPUTED),
    CANCEL(byPayer = true, SettlementStatus.PENDING, SettlementStatus.DISPUTED),
    ;

    fun isFor(
        settlement: Settlement,
        userId: UUID,
    ): Boolean = userId == if (byPayer) settlement.payerId else settlement.recipientId

    fun isPossible(settlement: Settlement): Boolean = settlement.isOpen && settlement.status in from
}
