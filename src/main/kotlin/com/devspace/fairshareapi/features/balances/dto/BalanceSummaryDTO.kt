package com.devspace.fairshareapi.features.balances.dto

import java.math.BigDecimal
import java.util.*

data class BalanceSummaryDTO(
    val groupId: UUID,
    val currency: String,
    val totalOwed: BigDecimal,
    val totalOwing: BigDecimal,
    val raw: List<RawBalanceDTO> = emptyList(),
    val simplified: List<SimplifiedPaymentDTO> = emptyList()
)
