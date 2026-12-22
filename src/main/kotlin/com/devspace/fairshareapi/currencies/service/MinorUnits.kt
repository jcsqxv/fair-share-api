package com.devspace.fairshareapi.currencies.service

import java.math.BigDecimal

/**
 * Turns a market rate (major units of [targetCurrency] per major unit of [baseCurrency]) into the
 * factor that converts minor units directly. For example, EUR to JPY at 160 gives 1.60, because a
 * cent is a hundredth of a euro and yen have no smaller unit.
 */
fun minorUnitMultiplier(
    rate: BigDecimal,
    baseCurrency: String,
    targetCurrency: String,
): BigDecimal {
    val baseDigits =
        java.util.Currency
            .getInstance(baseCurrency.uppercase())
            .defaultFractionDigits
    val targetDigits =
        java.util.Currency
            .getInstance(targetCurrency.uppercase())
            .defaultFractionDigits
    return rate.scaleByPowerOfTen(targetDigits - baseDigits)
}
