package com.devspace.fairshareapi.currencies.service

import com.devspace.fairshareapi.BaseIntegrationTest
import com.devspace.fairshareapi.currencies.dto.ExchangeRateResponse
import com.devspace.fairshareapi.shared.exception.ServiceUnavailableException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.cache.CacheManager
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.web.client.RestClient
import org.springframework.web.client.body
import java.math.BigDecimal

class ExchangeRateCacheServiceIntegrationTest : BaseIntegrationTest() {
    @Autowired
    lateinit var exchangeRateCacheService: ExchangeRateCacheService

    @Autowired
    lateinit var cacheManager: CacheManager

    @MockitoBean
    lateinit var restClient: RestClient

    @Test
    fun `getCachedConversionRate caches result and does not call provider again`() {
        val requestSpec: RestClient.RequestHeadersUriSpec<*> = mock()
        val responseSpec: RestClient.ResponseSpec = mock()
        val expected =
            ExchangeRateResponse(
                baseCurrency = "USD",
                targetCurrency = "GHS",
                rate = BigDecimal("12.50"),
                stale = false,
            )

        whenever(restClient.get()).thenReturn(requestSpec)
        whenever(requestSpec.uri(any<String>())).thenReturn(requestSpec)
        whenever(requestSpec.retrieve()).thenReturn(responseSpec)
        whenever(responseSpec.hint(any(), any())).thenReturn(responseSpec)
        whenever(responseSpec.body<ExchangeRateCacheService.ProviderAPIResponse>())
            .thenReturn(
                ExchangeRateCacheService.ProviderAPIResponse(
                    base = "USD",
                    date = "2026-01-01",
                    rates = mapOf("GHS" to BigDecimal("12.50")),
                ),
            )

        val first = exchangeRateCacheService.getCachedConversionRate("USD", "GHS")
        val second = exchangeRateCacheService.getCachedConversionRate("USD", "GHS")

        assertThat(first.rate).isEqualTo(expected.rate)
        assertThat(second.rate).isEqualTo(expected.rate)
        verify(restClient, times(1)).get()

        cacheManager.getCache("exchangeRates")?.evict("USD_GHS")
    }

    @Test
    fun `getCachedConversionRate throws ServiceUnavailableException when provider returns null`() {
        val requestSpec: RestClient.RequestHeadersUriSpec<*> = mock()
        val responseSpec: RestClient.ResponseSpec = mock()

        whenever(restClient.get()).thenReturn(requestSpec)
        whenever(requestSpec.uri(any<String>())).thenReturn(requestSpec)
        whenever(requestSpec.retrieve()).thenReturn(responseSpec)
        whenever(responseSpec.hint(any(), any())).thenReturn(responseSpec)
        whenever(responseSpec.body<ExchangeRateCacheService.ProviderAPIResponse>())
            .thenReturn(null)

        assertThrows<ServiceUnavailableException> {
            exchangeRateCacheService.getCachedConversionRate("USD", "EUR")
        }
    }

    @Test
    fun `getCachedConversionRate throws ServiceUnavailableException when rates map does not contain target currency`() {
        val requestSpec: RestClient.RequestHeadersUriSpec<*> = mock()
        val responseSpec: RestClient.ResponseSpec = mock()

        whenever(restClient.get()).thenReturn(requestSpec)
        whenever(requestSpec.uri(any<String>())).thenReturn(requestSpec)
        whenever(requestSpec.retrieve()).thenReturn(responseSpec)
        whenever(responseSpec.hint(any(), any())).thenReturn(responseSpec)
        whenever(responseSpec.body<ExchangeRateCacheService.ProviderAPIResponse>())
            .thenReturn(
                ExchangeRateCacheService.ProviderAPIResponse(
                    base = "USD",
                    date = "2026-01-01",
                    rates = emptyMap(),
                ),
            )

        assertThrows<ServiceUnavailableException> {
            exchangeRateCacheService.getCachedConversionRate("USD", "GHS")
        }
    }
}
