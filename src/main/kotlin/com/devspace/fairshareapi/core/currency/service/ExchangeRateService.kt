package com.devspace.fairshareapi.core.currency.service

import com.devspace.fairshareapi.core.currency.Currency
import com.devspace.fairshareapi.core.currency.CurrencyProperties
import com.devspace.fairshareapi.core.currency.ExchangeRateResponse
import org.springframework.cache.CacheManager
import org.springframework.cache.get
import org.springframework.stereotype.Service

@Service
class ExchangeRateService(
    private val exchangeRateCacheService: ExchangeRateCacheService,
    private val cacheManager: CacheManager,
    private val currencyProperties: CurrencyProperties
) {

    fun getConversionRate(baseCurrency: String, targetCurrency: String): ExchangeRateResponse {
        return try {
            exchangeRateCacheService.getCachedConversionRate(baseCurrency, targetCurrency)
        } catch (ex: Exception) {
            val cacheKey = "${baseCurrency}_${targetCurrency}"
            val cached = cacheManager.getCache("exchangeRates")
                ?.get<ExchangeRateResponse>(cacheKey)

            cached?.copy(stale = true) ?: throw ex
        }
    }

    fun getSupportedCurrencies(): List<Currency> {
        return currencyProperties.supported
    }
}
