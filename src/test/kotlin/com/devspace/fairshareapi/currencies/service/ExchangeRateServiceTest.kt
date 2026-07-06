package com.devspace.fairshareapi.currencies.service

import com.devspace.fairshareapi.currencies.config.Currency
import com.devspace.fairshareapi.currencies.config.CurrencyProperties
import com.devspace.fairshareapi.currencies.dto.ExchangeRateResponse
import com.devspace.fairshareapi.shared.exception.ServiceUnavailableException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.springframework.cache.Cache
import org.springframework.cache.CacheManager
import java.math.BigDecimal

class ExchangeRateServiceTest {
    private val exchangeRateCacheService: ExchangeRateCacheService = mock()
    private val cacheManager: CacheManager = mock()
    private val cache: Cache = mock()
    private val currencyProperties: CurrencyProperties = mock()

    private lateinit var service: ExchangeRateService

    @BeforeEach
    fun setup() {
        service = ExchangeRateService(exchangeRateCacheService, cacheManager, currencyProperties)
    }

    @Test
    fun `getConversionRate returns cached rate on success`() {
        val expected =
            ExchangeRateResponse(
                baseCurrency = "USD",
                targetCurrency = "GHS",
                rate = BigDecimal("12.50"),
                stale = false,
            )
        whenever(exchangeRateCacheService.getCachedConversionRate("USD", "GHS")).thenReturn(expected)

        val result = service.getConversionRate("USD", "GHS")

        assertThat(result.baseCurrency).isEqualTo("USD")
        assertThat(result.targetCurrency).isEqualTo("GHS")
        assertThat(result.rate).isEqualTo(BigDecimal("12.50"))
        assertThat(result.stale).isFalse()
    }

    @Test
    fun `getConversionRate returns stale cached rate when provider fails`() {
        val staleResponse =
            ExchangeRateResponse(
                baseCurrency = "USD",
                targetCurrency = "GHS",
                rate = BigDecimal("12.50"),
                stale = false,
            )
        whenever(exchangeRateCacheService.getCachedConversionRate("USD", "GHS"))
            .thenThrow(ServiceUnavailableException(message = "Provider unavailable"))
        whenever(cacheManager.getCache("exchangeRates")).thenReturn(cache)
        whenever(cache.get("USD_GHS", ExchangeRateResponse::class.java)).thenReturn(staleResponse)

        val result = service.getConversionRate("USD", "GHS")

        assertThat(result.stale).isTrue()
        assertThat(result.rate).isEqualTo(BigDecimal("12.50"))
    }

    @Test
    fun `getConversionRate rethrows exception when provider fails and no cached value exists`() {
        val exception = ServiceUnavailableException(message = "Provider unavailable")
        whenever(exchangeRateCacheService.getCachedConversionRate("USD", "GHS")).thenThrow(exception)
        whenever(cacheManager.getCache("exchangeRates")).thenReturn(cache)
        whenever(cache.get("USD_GHS", ExchangeRateResponse::class.java)).thenReturn(null)

        assertThrows<ServiceUnavailableException> {
            service.getConversionRate("USD", "GHS")
        }
    }

    @Test
    fun `getConversionRate rethrows exception when cache returns null manager`() {
        whenever(exchangeRateCacheService.getCachedConversionRate(any(), any()))
            .thenThrow(ServiceUnavailableException(message = "Provider unavailable"))
        whenever(cacheManager.getCache("exchangeRates")).thenReturn(null)

        assertThrows<ServiceUnavailableException> {
            service.getConversionRate("USD", "GHS")
        }
    }

    @Test
    fun `getSupportedCurrencies returns list from properties`() {
        val currencies =
            listOf(
                Currency(code = "USD", name = "US Dollar", country = "United States"),
                Currency(code = "GHS", name = "Ghanaian Cedi", country = "Ghana"),
            )
        whenever(currencyProperties.supported).thenReturn(currencies)

        val result = service.getSupportedCurrencies()

        assertThat(result).hasSize(2)
        assertThat(result.map { it.code }).containsExactly("USD", "GHS")
    }

    @Test
    fun `getSupportedCurrencies returns empty list when no currencies configured`() {
        whenever(currencyProperties.supported).thenReturn(emptyList())

        val result = service.getSupportedCurrencies()

        assertThat(result).isEmpty()
    }

    @Test
    fun `isCurrencySupported returns true when currency code exists`() {
        val currencies =
            listOf(
                Currency(code = "USD", name = "US Dollar", country = "United States"),
            )
        whenever(currencyProperties.supported).thenReturn(currencies)

        val result = service.isCurrencySupported("USD")

        assertThat(result).isTrue()
    }

    @Test
    fun `isCurrencySupported returns false when currency code does not exist`() {
        val currencies =
            listOf(
                Currency(code = "USD", name = "US Dollar", country = "United States"),
            )
        whenever(currencyProperties.supported).thenReturn(currencies)

        val result = service.isCurrencySupported("GHS")

        assertThat(result).isFalse()
    }
}
