package com.devspace.fairshareapi.features.balances.dto

import java.math.BigDecimal
import java.util.*

data class SimplifiedPaymentDTO(
    val payerUserId: UUID,
    val payerDisplayName: String,
    val recipientUserId: UUID,
    val recipientDisplayName: String,
    val amount: BigDecimal
)
