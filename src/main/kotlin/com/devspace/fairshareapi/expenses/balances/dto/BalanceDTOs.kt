package com.devspace.fairshareapi.expenses.balances.dto

import com.devspace.fairshareapi.shared.openapi.MINOR_UNITS
import io.swagger.v3.oas.annotations.media.Schema
import java.util.UUID

/**
 * The group's balances as seen by the caller. Amounts are minor units of [currency]. [totalOwed] is what
 * the caller is owed and [totalOwing] what they owe; at most one of the two is non-zero.
 */
data class BalanceSummaryDTO(
    val groupId: UUID,
    val currency: String,
    @field:Schema(description = MINOR_UNITS)
    val totalOwed: Long,
    @field:Schema(description = MINOR_UNITS)
    val totalOwing: Long,
    val raw: List<RawBalanceDTO> = emptyList(),
    val simplified: List<SimplifiedPaymentDTO> = emptyList(),
)

/** Before simplification: [fromUserId] owes [toUserId] [amount], after both directions are netted. */
data class RawBalanceDTO(
    val fromUserId: UUID,
    val fromDisplayName: String,
    val toUserId: UUID,
    val toDisplayName: String,
    @field:Schema(description = MINOR_UNITS)
    val amount: Long,
)

/**
 * One payment of a short plan that clears the group: [payerUserId] pays [recipientUserId] [amount]. The plan
 * needs at most one payment fewer than the people with a balance.
 */
data class SimplifiedPaymentDTO(
    val payerUserId: UUID,
    val payerDisplayName: String,
    val recipientUserId: UUID,
    val recipientDisplayName: String,
    @field:Schema(description = MINOR_UNITS)
    val amount: Long,
)

/**
 * What the caller ([fromUserId]) and [toUserId] owe each other, in minor units of [currency]. A positive
 * [amount] means the caller owes [toUserId]; a negative one means [toUserId] owes the caller; zero, even.
 */
data class BilateralBalanceDTO(
    val fromUserId: UUID,
    val toUserId: UUID,
    @field:Schema(description = MINOR_UNITS)
    val amount: Long,
    val currency: String,
)
