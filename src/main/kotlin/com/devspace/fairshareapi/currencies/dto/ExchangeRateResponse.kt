package com.devspace.fairshareapi.currencies.dto

import java.math.BigDecimal

data class ExchangeRateResponse(
    val baseCurrency: String,
    val targetCurrency: String,
    val rate: BigDecimal,
    val stale: Boolean,
)
