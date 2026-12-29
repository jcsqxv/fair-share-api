package com.devspace.fairshareapi.expenses.balances.dto

import com.devspace.fairshareapi.groups.domain.MemberStatus
import com.devspace.fairshareapi.shared.openapi.MINOR_UNITS
import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDate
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
    @field:Schema(
        description = "The expenses with something on hold, latest first. None of it counts in the figures above.",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val onHold: List<ExpenseOnHoldDTO> = emptyList(),
)

/** An expense that isn't deleted and has something on hold. */
data class ExpenseOnHoldDTO(
    val expenseId: UUID,
    val title: String,
    val expenseDate: LocalDate,
    @field:Schema(description = "How much of the expense is on hold. $MINOR_UNITS")
    val amount: Long,
    @field:Schema(description = "How much of what the caller paid is on hold. $MINOR_UNITS")
    val yourPaid: Long,
    @field:Schema(description = "How much of the caller's share is on hold. $MINOR_UNITS")
    val yourShare: Long,
    @field:Schema(
        description =
            "Whose objections hold it. Empty when they have ended and only what was on hold for someone who then left " +
                "the group still is.",
    )
    val objectedBy: List<ObjectorDTO>,
)

data class ObjectorDTO(
    val userId: UUID,
    val displayName: String,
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

/** How everyone's balance in the group came about. Amounts are minor units of [currency]. */
data class BalanceTotalsDTO(
    val groupId: UUID,
    val currency: String,
    @field:Schema(
        description =
            "Every active member, and anyone who left or was removed if one of their figures isn't zero. " +
                "Active members come first, then by the date they joined.",
    )
    val members: List<MemberTotalsDTO>,
)

/** One member's figures: [paid] less [share], plus [sent], less [received], is [balance]. Deleted expenses and what is on hold don't count. */
data class MemberTotalsDTO(
    val userId: UUID,
    val displayName: String,
    val avatarUrl: String?,
    val status: MemberStatus,
    @field:Schema(description = "What they paid towards expenses. $MINOR_UNITS")
    val paid: Long,
    @field:Schema(description = "Their part of the expenses. $MINOR_UNITS")
    val share: Long,
    @field:Schema(description = "What they paid back to others, in confirmed settlements. $MINOR_UNITS")
    val sent: Long,
    @field:Schema(description = "What others paid back to them, in confirmed settlements. $MINOR_UNITS")
    val received: Long,
    @field:Schema(description = "Positive: they are owed this much. Negative: they owe it. $MINOR_UNITS")
    val balance: Long,
    @field:Schema(
        description = "What they paid that is on hold; not in `paid`. $MINOR_UNITS",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val paidOnHold: Long = 0,
    @field:Schema(
        description = "Their part of the expenses that is on hold; not in `share`. $MINOR_UNITS",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val shareOnHold: Long = 0,
)
