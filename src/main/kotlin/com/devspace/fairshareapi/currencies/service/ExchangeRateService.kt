package com.devspace.fairshareapi.currencies.service

import com.devspace.fairshareapi.currencies.dto.Currency
import com.devspace.fairshareapi.currencies.dto.ExchangeRateResponse
import com.devspace.fairshareapi.shared.exception.ServiceUnavailableException
import com.devspace.fairshareapi.shared.exception.UnsupportedCurrencyException
import org.springframework.cache.CacheManager
import org.springframework.cache.get
import org.springframework.stereotype.Service
import org.springframework.web.client.RestClientException
import java.math.BigDecimal

@Service
class ExchangeRateService(
    private val exchangeRateCacheService: ExchangeRateCacheService,
    private val cacheManager: CacheManager,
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

    /**
     * Retrieves the market exchange rate and scales it to a minor-unit multiplier.
     * Use this when multiplying stored minor units directly.
     */
    fun getMinorUnitMultiplier(
        baseCurrency: String,
        targetCurrency: String,
    ): BigDecimal {
        if (baseCurrency.equals(targetCurrency, ignoreCase = true)) {
            return BigDecimal.ONE
        }

        val marketRate = getConversionRate(baseCurrency, targetCurrency).rate

        val baseFractionDigits =
            java.util.Currency
                .getInstance(baseCurrency)
                .defaultFractionDigits
        val targetFractionDigits =
            java.util.Currency
                .getInstance(targetCurrency)
                .defaultFractionDigits

        return marketRate.scaleByPowerOfTen(targetFractionDigits - baseFractionDigits)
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

    fun getSupportedCurrencies(): List<Currency> = exchangeRateCacheService.fetchSupportedCurrencies()

    fun isCurrencySupported(code: String): Boolean =
        getSupportedCurrencies().any {
            it.code.equals(code, ignoreCase = true)
        }

    fun validateCurrencyCode(code: String) {
        if (!isCurrencySupported(code)) {
            throw UnsupportedCurrencyException(code)
        }
    }
}
