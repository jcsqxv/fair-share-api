package com.devspace.fairshareapi.currencies.service

import com.devspace.fairshareapi.currencies.config.Currency
import com.devspace.fairshareapi.currencies.config.CurrencyProperties
import com.devspace.fairshareapi.currencies.dto.ExchangeRateResponse
import com.devspace.fairshareapi.shared.exception.ServiceUnavailableException
import com.devspace.fairshareapi.shared.exception.UnsupportedCurrencyException
import org.springframework.cache.CacheManager
import org.springframework.cache.get
import org.springframework.stereotype.Service
import org.springframework.web.client.RestClientException

@Service
class ExchangeRateService(
    private val exchangeRateCacheService: ExchangeRateCacheService,
    private val cacheManager: CacheManager,
    private val currencyProperties: CurrencyProperties,
) {
    fun getConversionRate(
        baseCurrency: String,
        targetCurrency: String,
    ): ExchangeRateResponse =
        try {
            exchangeRateCacheService.getCachedConversionRate(baseCurrency, targetCurrency)
        } catch (ex: RestClientException) {
            staleFallback(baseCurrency, targetCurrency) ?: throw ex
        } catch (ex: ServiceUnavailableException) {
            staleFallback(baseCurrency, targetCurrency) ?: throw ex
        }

    private fun staleFallback(
        baseCurrency: String,
        targetCurrency: String,
    ): ExchangeRateResponse? {
        val cacheKey = "${baseCurrency}_$targetCurrency"
        val cached =
            cacheManager
                .getCache("exchangeRates")
                ?.get<ExchangeRateResponse>(cacheKey)

        return cached?.copy(stale = true)
    }

    fun getSupportedCurrencies(): List<Currency> = currencyProperties.supported

    fun isCurrencySupported(code: String): Boolean =
        currencyProperties.supported.any {
            it.code.equals(code, ignoreCase = true)
        }

    fun validateCurrencyCode(code: String) {
        if (!isCurrencySupported(code)) {
            throw UnsupportedCurrencyException(code)
        }
    }
}
