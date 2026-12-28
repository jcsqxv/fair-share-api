package com.devspace.fairshareapi.currencies.service

import com.devspace.fairshareapi.currencies.dto.Currency
import com.devspace.fairshareapi.currencies.dto.ExchangeRateResponse
import com.devspace.fairshareapi.shared.exception.ServiceUnavailableException
import com.fasterxml.jackson.annotation.JsonProperty
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.cache.annotation.Cacheable
import org.springframework.core.ParameterizedTypeReference
import org.springframework.stereotype.Service
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.client.body
import java.math.BigDecimal
import java.time.LocalDate

@Service
class ExchangeRateCacheService(
    private val restClient: RestClient,
    @param:Value($$"${app.exchange-rates.provider-url}")
    private val providerUrl: String,
) {
    private val logger = LoggerFactory.getLogger(this::class.java)

    init {
        // An old EXCHANGE_RATE_API_URL pointing at v1 overrides the v2 default and
        // breaks every currency call; say so at startup instead of failing later.
        if (!providerUrl.trimEnd('/').endsWith("/v2")) {
            logger.warn(
                "Exchange rate provider URL '{}' is not the Frankfurter v2 API; currency " +
                    "lookups will fail. Set EXCHANGE_RATE_API_URL to https://api.frankfurter.dev/v2.",
                providerUrl,
            )
        }
    }

    @Cacheable(value = ["exchangeRates"], key = "#baseCurrency + '_' + #targetCurrency")
    fun getCachedConversionRate(
        baseCurrency: String,
        targetCurrency: String,
    ): ExchangeRateResponse = fetchFromProvider(baseCurrency, targetCurrency, date = null)

    /**
     * The rate published on [date], or the provider's latest within 14 days before it (weekends,
     * holidays). The response's date says which. Only for past dates: the provider has no future rates.
     */
    @Cacheable(value = ["exchangeRates"], key = "#baseCurrency + '_' + #targetCurrency + '_' + #date")
    fun getCachedConversionRateOn(
        baseCurrency: String,
        targetCurrency: String,
        date: LocalDate,
    ): ExchangeRateResponse = fetchFromProvider(baseCurrency, targetCurrency, date)

    /** [getCachedConversionRateOn] for a date long enough ago that its rate can no longer change: kept for weeks. */
    @Cacheable(value = ["historicalRates"], key = "#baseCurrency + '_' + #targetCurrency + '_' + #date")
    fun getCachedHistoricalRate(
        baseCurrency: String,
        targetCurrency: String,
        date: LocalDate,
    ): ExchangeRateResponse = fetchFromProvider(baseCurrency, targetCurrency, date)

    private fun fetchFromProvider(
        baseCurrency: String,
        targetCurrency: String,
        date: LocalDate?,
    ): ExchangeRateResponse {
        val dateQuery = date?.let { "?date=$it" } ?: ""
        val response =
            restClient
                .get()
                .uri("$providerUrl/rate/$baseCurrency/$targetCurrency$dateQuery")
                .retrieve()
                .body<ProviderAPIResponse>()

        if (response == null) {
            throw ServiceUnavailableException(message = "Provider service not available")
        }

        return ExchangeRateResponse(
            baseCurrency = response.base,
            targetCurrency = response.quote,
            rate = response.rate,
            stale = false,
            date = LocalDate.parse(response.date),
        )
    }

    /**
     * Failures and empty lists throw [ServiceUnavailableException] (503). A thrown
     * exception is never cached, so the next request tries the provider again
     * instead of treating every currency as unsupported until the cache expires.
     */
    @Cacheable("supportedCurrencies")
    fun fetchSupportedCurrencies(): List<Currency> {
        val response =
            try {
                restClient
                    .get()
                    .uri("$providerUrl/currencies")
                    .retrieve()
                    .body(object : ParameterizedTypeReference<List<ProviderCurrencyDTO>>() {})
            } catch (ex: RestClientException) {
                logger.warn("Currency provider request failed: {}", ex.message)
                throw ServiceUnavailableException(message = "Currency list is temporarily unavailable.")
            }

        val currencies =
            response.orEmpty().filter { it.isConvertible() }.map {
                Currency(
                    code = it.isoCode,
                    name = it.name,
                    endDate = it.endDate,
                    decimals = minorUnitDigits(it.isoCode),
                )
            }

        if (currencies.isEmpty()) {
            logger.warn("Currency provider returned no usable currencies")
            throw ServiceUnavailableException(message = "Currency list is temporarily unavailable.")
        }

        return currencies
    }

    data class ProviderAPIResponse(
        val date: String,
        val base: String,
        val quote: String,
        val rate: BigDecimal,
    )

    /**
     * Only national currencies that [java.util.Currency] knows, with defined minor
     * units, can be converted: the minor-unit maths uses its fraction digits.
     * This leaves out crypto, metals, and codes such as GGP or XDR.
     */
    private fun ProviderCurrencyDTO.isConvertible(): Boolean {
        if (type != "currency") return false
        val digits = runCatching { minorUnitDigits(isoCode) }.getOrNull() ?: return false
        return digits >= 0
    }

    // Frankfurter v2 /currencies entry. Crypto, metal and some regional entries
    // have no ISO numeric code, so it is nullable.
    data class ProviderCurrencyDTO(
        @JsonProperty("iso_code") val isoCode: String,
        @JsonProperty("iso_numeric") val isoNumeric: String?,
        val name: String,
        val type: String?,
        val symbol: String?,
        @JsonProperty("start_date") val startDate: LocalDate?,
        @JsonProperty("end_date") val endDate: LocalDate,
    )
}
