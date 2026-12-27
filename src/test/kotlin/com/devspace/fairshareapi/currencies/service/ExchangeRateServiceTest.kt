package com.devspace.fairshareapi.currencies.service

import com.devspace.fairshareapi.currencies.dto.Currency
import com.devspace.fairshareapi.currencies.dto.ExchangeRateResponse
import com.devspace.fairshareapi.shared.exception.ServiceUnavailableException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.cache.Cache
import org.springframework.cache.CacheManager
import org.springframework.web.client.ResourceAccessException
import java.math.BigDecimal
import java.time.LocalDate
import java.time.ZoneOffset

class ExchangeRateServiceTest {
    private val exchangeRateCacheService: ExchangeRateCacheService = mock()
    private val cacheManager: CacheManager = mock()
    private val cache: Cache = mock()

    private lateinit var service: ExchangeRateService

    @BeforeEach
    fun setup() {
        service = ExchangeRateService(exchangeRateCacheService, cacheManager)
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
    fun `getSupportedCurrencies returns list from provider`() {
        val currencies =
            listOf(
                Currency(code = "USD", name = "US Dollar", endDate = LocalDate.now(), decimals = 2),
                Currency(code = "GHS", name = "Ghanaian Cedi", endDate = LocalDate.now(), decimals = 2),
            )
        whenever(exchangeRateCacheService.fetchSupportedCurrencies()).thenReturn(currencies)

        val result = service.getSupportedCurrencies()

        assertThat(result).hasSize(2)
        assertThat(result.map { it.code }).containsExactly("USD", "GHS")
    }

    @Test
    fun `getSupportedCurrencies returns empty list when no currencies configured`() {
        whenever(exchangeRateCacheService.fetchSupportedCurrencies()).thenReturn(emptyList())

        val result = service.getSupportedCurrencies()

        assertThat(result).isEmpty()
    }

    @Test
    fun `isCurrencySupported returns true when currency code exists`() {
        val currencies =
            listOf(
                Currency(code = "USD", name = "US Dollar", endDate = LocalDate.now(), decimals = 2),
            )
        whenever(exchangeRateCacheService.fetchSupportedCurrencies()).thenReturn(currencies)

        val result = service.isCurrencySupported("USD")

        assertThat(result).isTrue()
    }

    @Test
    fun `isCurrencySupported returns false when currency code does not exist`() {
        val currencies =
            listOf(
                Currency(code = "USD", name = "US Dollar", endDate = LocalDate.now(), decimals = 2),
            )
        whenever(exchangeRateCacheService.fetchSupportedCurrencies()).thenReturn(currencies)

        val result = service.isCurrencySupported("GHS")

        assertThat(result).isFalse()
    }

    @Test
    fun `getRateOn uses the latest rate for today, because the provider has no future rates`() {
        val latest = ExchangeRateResponse("EUR", "USD", BigDecimal("1.1"), stale = false, date = LocalDate.now(ZoneOffset.UTC))
        whenever(exchangeRateCacheService.getCachedConversionRate("EUR", "USD")).thenReturn(latest)

        val result = service.getRateOn("EUR", "USD", LocalDate.now(ZoneOffset.UTC))

        assertThat(result).isEqualTo(latest)
        verify(exchangeRateCacheService, never()).getCachedConversionRateOn(any(), any(), any())
    }

    @Test
    fun `getRateOn asks for a past date's rate`() {
        val date = LocalDate.now(ZoneOffset.UTC).minusDays(30)
        val dated = ExchangeRateResponse("EUR", "USD", BigDecimal("1.08"), stale = false, date = date)
        whenever(exchangeRateCacheService.getCachedHistoricalRate("EUR", "USD", date)).thenReturn(dated)

        assertThat(service.getRateOn("EUR", "USD", date)).isEqualTo(dated)
    }

    @Test
    fun `a network error with nothing cached becomes a 503`() {
        val date = LocalDate.now(ZoneOffset.UTC).minusDays(30)
        whenever(exchangeRateCacheService.getCachedHistoricalRate("EUR", "USD", date))
            .thenThrow(ResourceAccessException("timed out"))
        whenever(cacheManager.getCache("historicalRates")).thenReturn(cache)

        assertThrows<ServiceUnavailableException> { service.getRateOn("EUR", "USD", date) }
    }

    @Test
    fun `getMinorUnitMultiplier scales a dated market rate to minor units`() {
        val date = LocalDate.now(ZoneOffset.UTC).minusDays(30)
        whenever(exchangeRateCacheService.getCachedHistoricalRate("USD", "JPY", date))
            .thenReturn(ExchangeRateResponse("USD", "JPY", BigDecimal("149.5"), stale = false, date = date))

        // One cent is 1.495 yen
        assertThat(service.getMinorUnitMultiplier("USD", "JPY", date)).isEqualByComparingTo(BigDecimal("1.495"))
    }
}
