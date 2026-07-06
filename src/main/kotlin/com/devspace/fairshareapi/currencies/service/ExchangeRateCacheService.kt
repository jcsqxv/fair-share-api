package com.devspace.fairshareapi.currencies.service

import com.devspace.fairshareapi.currencies.dto.ExchangeRateResponse
import com.devspace.fairshareapi.shared.exception.ServiceUnavailableException
import org.springframework.beans.factory.annotation.Value
import org.springframework.cache.annotation.Cacheable
import org.springframework.stereotype.Service
import org.springframework.web.client.RestClient
import org.springframework.web.client.body
import java.math.BigDecimal

@Service
class ExchangeRateCacheService(
    private val restClient: RestClient,
    @param:Value($$"${app.exchange-rates.provider-url}")
    private val providerUrl: String,
) {
    @Cacheable(value = ["exchangeRates"], key = "#baseCurrency + '_' + #targetCurrency")
    fun getCachedConversionRate(
        baseCurrency: String,
        targetCurrency: String,
    ): ExchangeRateResponse = fetchFromProvider(baseCurrency, targetCurrency)

    private fun fetchFromProvider(
        baseCurrency: String,
        targetCurrency: String,
    ): ExchangeRateResponse {
        val response =
            restClient
                .get()
                .uri("$providerUrl/latest?base=$baseCurrency&symbols=$targetCurrency")
                .retrieve()
                .body<ProviderAPIResponse>()

        if (response == null) {
            throw ServiceUnavailableException(message = "Provider service not available")
        }

        val rate =
            response.rates[targetCurrency]
                ?: throw ServiceUnavailableException(message = "Provider returned no rate for $targetCurrency")

        return ExchangeRateResponse(
            baseCurrency = response.base,
            targetCurrency = targetCurrency,
            rate = rate,
            stale = false,
        )
    }

    data class ProviderAPIResponse(
        val base: String,
        val date: String,
        val rates: Map<String, BigDecimal>,
    )
}
