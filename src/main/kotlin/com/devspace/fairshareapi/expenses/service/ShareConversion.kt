package com.devspace.fairshareapi.expenses.service

import com.devspace.fairshareapi.currencies.service.minorUnitMultiplier
import com.devspace.fairshareapi.shared.exception.BusinessRuleException
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Converts an expense entered in one currency into another, in minor units, so that the converted
 * shares (or payments) always add up exactly to the converted total.
 */
internal object ShareConversion {
    data class Converted(
        val total: Long,
        val shares: List<Long>,
    )

    /**
     * The total is rounded to the nearest unit. Each share is rounded down, then the units still
     * missing go one each to the shares that lost the most in rounding, ties in the order given.
     */
    fun convert(
        originalTotal: Long,
        originalShares: List<Long>,
        rate: BigDecimal,
        fromCurrency: String,
        toCurrency: String,
        part: String = "share",
    ): Converted {
        val multiplier = minorUnitMultiplier(rate, fromCurrency, toCurrency)

        val converted = originalTotal.toBigDecimal().multiply(multiplier).setScale(0, RoundingMode.HALF_UP)
        if (converted > Long.MAX_VALUE.toBigDecimal()) {
            throw BusinessRuleException("The amount is too large to convert to $toCurrency.")
        }
        val total = converted.longValueExact()
        if (total < 1) {
            throw BusinessRuleException("The amount is too small to convert to $toCurrency.")
        }

        val exact = originalShares.map { it.toBigDecimal().multiply(multiplier) }
        val shares = exact.map { it.setScale(0, RoundingMode.FLOOR).longValueExact() }.toMutableList()

        // Rounding the total and flooring the shares leaves between 0 and one unit per share to hand out
        val missing = (total - shares.sum()).toInt()
        exact.indices
            .sortedByDescending { exact[it].subtract(shares[it].toBigDecimal()) }
            .take(missing)
            .forEach { shares[it] += 1 }

        if (shares.any { it < 1 }) {
            throw BusinessRuleException("A $part is too small to convert to $toCurrency.")
        }
        return Converted(total, shares)
    }
}
