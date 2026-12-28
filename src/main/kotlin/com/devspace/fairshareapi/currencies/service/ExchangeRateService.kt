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
import java.time.LocalDate
import java.time.ZoneOffset

@Service
class ExchangeRateService(
    private val exchangeRateCacheService: ExchangeRateCacheService,
    private val cacheManager: CacheManager,
) {
    fun getConversionRate(
        baseCurrency: String,
        targetCurrency: String,
    ): ExchangeRateResponse =
        withStaleFallback("${baseCurrency}_$targetCurrency") {
            exchangeRateCacheService.getCachedConversionRate(baseCurrency, targetCurrency)
        }

    /**
     * The market rate for [date]. The provider has no rates for the future, so today or later
     * gives the latest rate. The response's date is the date the rate was published.
     */
    fun getRateOn(
        baseCurrency: String,
        targetCurrency: String,
        date: LocalDate,
    ): ExchangeRateResponse {
        val today = LocalDate.now(ZoneOffset.UTC)
        if (!date.isBefore(today)) {
            return getConversionRate(baseCurrency, targetCurrency)
        }
        val key = "${baseCurrency}_${targetCurrency}_$date"
        // A recent day's rate may not be published or settled yet; an older one never changes
        if (date.isBefore(today.minusDays(RECENT_DAYS))) {
            return withStaleFallback(key, cache = "historicalRates") {
                exchangeRateCacheService.getCachedHistoricalRate(baseCurrency, targetCurrency, date)
            }
        }
        return withStaleFallback(key) {
            exchangeRateCacheService.getCachedConversionRateOn(baseCurrency, targetCurrency, date)
        }
    }

    /** [getRateOn] as a factor for minor units (see [minorUnitMultiplier]). */
    fun getMinorUnitMultiplier(
        baseCurrency: String,
        targetCurrency: String,
        date: LocalDate,
    ): BigDecimal {
        if (baseCurrency.equals(targetCurrency, ignoreCase = true)) {
            return BigDecimal.ONE
        }
        return minorUnitMultiplier(getRateOn(baseCurrency, targetCurrency, date).rate, baseCurrency, targetCurrency)
    }

    /**
     * Falls back to the last cached rate when the provider fails. With nothing cached, a network
     * error becomes a 503 instead of an unexplained 500.
     */
    private fun withStaleFallback(
        cacheKey: String,
        cache: String = "exchangeRates",
        fetch: () -> ExchangeRateResponse,
    ): ExchangeRateResponse =
        try {
            fetch()
        } catch (ex: RestClientException) {
            staleFallback(cache, cacheKey)
                ?: throw ServiceUnavailableException(message = "Exchange rates are temporarily unavailable.")
        } catch (ex: ServiceUnavailableException) {
            staleFallback(cache, cacheKey) ?: throw ex
        }

    private fun staleFallback(
        cache: String,
        cacheKey: String,
    ): ExchangeRateResponse? {
        val cached =
            cacheManager
                .getCache(cache)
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

    private companion object {
        // Days before today whose rates still use the short-lived cache
        const val RECENT_DAYS = 2L
    }
}
