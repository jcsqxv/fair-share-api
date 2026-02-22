package com.devspace.fairshareapi.features.balances.dto

import java.math.BigDecimal
import java.util.*

data class RawBalanceDTO(
    val fromUserId: UUID,
    val fromDisplayName: String,
    val toUserId: UUID,
    val toDisplayName: String,
    val amount: BigDecimal
)
