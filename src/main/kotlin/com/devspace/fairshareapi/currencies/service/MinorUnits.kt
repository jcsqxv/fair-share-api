package com.devspace.fairshareapi.currencies.service

import java.math.BigDecimal

/**
 * How many decimals [currency]'s amounts are counted in, or -1 for a code without defined minor
 * units, such as XDR. Fails for a code [java.util.Currency] doesn't know.
 */
fun minorUnitDigits(currency: String): Int =
    java.util.Currency
        .getInstance(currency.uppercase())
        .defaultFractionDigits

/**
 * Turns a market rate (major units of [targetCurrency] per major unit of [baseCurrency]) into the
 * factor that converts minor units directly. For example, EUR to JPY at 160 gives 1.60, because a
 * cent is a hundredth of a euro and yen have no smaller unit.
 */
fun minorUnitMultiplier(
    rate: BigDecimal,
    baseCurrency: String,
    targetCurrency: String,
): BigDecimal = rate.scaleByPowerOfTen(minorUnitDigits(targetCurrency) - minorUnitDigits(baseCurrency))
