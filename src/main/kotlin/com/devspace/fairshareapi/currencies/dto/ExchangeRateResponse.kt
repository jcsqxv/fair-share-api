package com.devspace.fairshareapi.currencies.dto

import java.math.BigDecimal
import java.time.LocalDate

/** A market rate: one unit of [baseCurrency] in [targetCurrency], as published on [date]. */
data class ExchangeRateResponse(
    val baseCurrency: String,
    val targetCurrency: String,
    val rate: BigDecimal,
    val stale: Boolean,
    val date: LocalDate? = null,
)
