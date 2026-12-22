package com.devspace.fairshareapi.expenses.service

import com.devspace.fairshareapi.shared.exception.BusinessRuleException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal
import kotlin.random.Random

class ShareConversionTest {
    @Test
    fun `the same currency leaves the total and shares as they are`() {
        val result = ShareConversion.convert(1001L, listOf(334L, 334L, 333L), BigDecimal.ONE, "USD", "USD")

        assertThat(result.total).isEqualTo(1001L)
        assertThat(result.shares).containsExactly(334L, 334L, 333L)
    }

    @Test
    fun `euros to dollars split three ways still add up to the converted total`() {
        // EUR 100.00 at 1.1 = USD 110.00; each 33.34 / 33.33 / 33.33 share is 36.674 / 36.663 / 36.663
        val result = ShareConversion.convert(10000L, listOf(3334L, 3333L, 3333L), BigDecimal("1.1"), "EUR", "USD")

        assertThat(result.total).isEqualTo(11000L)
        assertThat(result.shares).containsExactly(3668L, 3666L, 3666L)
        assertThat(result.shares.sum()).isEqualTo(result.total)
    }

    @Test
    fun `yen, which has no decimals, converts to dollars`() {
        // JPY 1500 at 0.0067 = USD 10.05
        val result = ShareConversion.convert(1500L, listOf(750L, 750L), BigDecimal("0.0067"), "JPY", "USD")

        assertThat(result.total).isEqualTo(1005L)
        assertThat(result.shares).containsExactly(503L, 502L)
    }

    @Test
    fun `dollars convert to yen`() {
        // USD 10.00 at 149.5 = JPY 1495
        val result = ShareConversion.convert(1000L, listOf(500L, 500L), BigDecimal("149.5"), "USD", "JPY")

        assertThat(result.total).isEqualTo(1495L)
        assertThat(result.shares).containsExactly(748L, 747L)
    }

    @Test
    fun `Kuwaiti dinar, which has three decimals, converts to cedis`() {
        // KWD 1.000 at 49.8765 = GHS 49.88 (49.8765 rounds half up)
        val result = ShareConversion.convert(1000L, listOf(1000L), BigDecimal("49.8765"), "KWD", "GHS")

        assertThat(result.total).isEqualTo(4988L)
        assertThat(result.shares).containsExactly(4988L)
    }

    @Test
    fun `missing units go to the shares that lost the most in rounding, ties in request order`() {
        // Four equal shares of 2.5 each, total 10: every share has the same fraction
        val tie = ShareConversion.convert(4L, listOf(1L, 1L, 1L, 1L), BigDecimal("2.5"), "USD", "USD")
        assertThat(tie.shares).containsExactly(3L, 3L, 2L, 2L)

        // 0.6, 1.8 and 2.1 cents: the 0.6 and 0.8 fractions get the two missing units
        val biggest = ShareConversion.convert(15L, listOf(2L, 6L, 7L), BigDecimal("0.3"), "USD", "USD")
        assertThat(biggest.total).isEqualTo(5L)
        assertThat(biggest.shares).containsExactly(1L, 2L, 2L)
    }

    @Test
    fun `a total that would round to nothing is refused`() {
        assertThrows<BusinessRuleException> {
            // JPY 1 at 0.004 = USD 0.004, which rounds to 0 cents
            ShareConversion.convert(1L, listOf(1L), BigDecimal("0.004"), "JPY", "USD")
        }
    }

    @Test
    fun `a share that would round to nothing is refused`() {
        // JPY 1001 at 0.004 = USD 4.00, and the JPY 1 share is worth 0.4 cents with no unit left to round it up
        assertThrows<BusinessRuleException> {
            ShareConversion.convert(1001L, listOf(1000L, 1L), BigDecimal("0.004"), "JPY", "USD")
        }
    }

    @Test
    fun `random amounts and rates always add up exactly`() {
        val random = Random(42)
        val pairs = listOf("EUR" to "USD", "JPY" to "USD", "USD" to "JPY", "KWD" to "GHS", "GHS" to "KWD", "IDR" to "USD")
        repeat(1000) {
            val (from, to) = pairs[random.nextInt(pairs.size)]
            val shares = List(random.nextInt(1, 8)) { random.nextLong(1_000L, 10_000_000L) }
            val rate = BigDecimal(random.nextDouble(0.5, 200.0)).setScale(6, java.math.RoundingMode.HALF_UP)

            val result = ShareConversion.convert(shares.sum(), shares, rate, from, to)

            assertThat(result.shares.sum()).isEqualTo(result.total)
            assertThat(result.shares).allMatch { it >= 1L }
        }
    }

    @Test
    fun `a total too large to store is refused`() {
        assertThrows<BusinessRuleException> {
            ShareConversion.convert(Long.MAX_VALUE, listOf(Long.MAX_VALUE), BigDecimal("2"), "USD", "EUR")
        }
    }
}
