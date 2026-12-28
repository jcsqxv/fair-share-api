package com.devspace.fairshareapi.currencies.service

import com.devspace.fairshareapi.shared.exception.ServiceUnavailableException
import org.assertj.core.api.Assertions.assertThatCode
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class CurrencyListWarmUpTest {
    private val cacheService: ExchangeRateCacheService = mock()

    @Test
    fun `the startup load fetches the currency list, which fills its cache`() {
        CurrencyListWarmUp(cacheService, enabled = true).warmUp()

        verify(cacheService).fetchSupportedCurrencies()
    }

    @Test
    fun `a failed startup load is only logged, and the first request tries again`() {
        whenever(cacheService.fetchSupportedCurrencies()).thenThrow(ServiceUnavailableException(message = "down"))

        assertThatCode { CurrencyListWarmUp(cacheService, enabled = true).warmUp() }.doesNotThrowAnyException()
    }

    @Test
    fun `switched off, nothing is fetched at startup`() {
        CurrencyListWarmUp(cacheService, enabled = false).onReady()

        verify(cacheService, never()).fetchSupportedCurrencies()
    }
}
