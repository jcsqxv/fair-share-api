package com.devspace.fairshareapi.expenses.balances.dto

import java.math.BigDecimal
import java.util.UUID

data class BalanceSummaryDTO(
    val groupId: UUID,
    val currency: String,
    val totalOwed: BigDecimal,
    val totalOwing: BigDecimal,
    val raw: List<RawBalanceDTO> = emptyList(),
    val simplified: List<SimplifiedPaymentDTO> = emptyList(),
)

data class RawBalanceDTO(
    val fromUserId: UUID,
    val fromDisplayName: String,
    val toUserId: UUID,
    val toDisplayName: String,
    val amount: BigDecimal,
)

data class SimplifiedPaymentDTO(
    val payerUserId: UUID,
    val payerDisplayName: String,
    val recipientUserId: UUID,
    val recipientDisplayName: String,
    val amount: BigDecimal,
)
