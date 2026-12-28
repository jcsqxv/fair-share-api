package com.devspace.fairshareapi.currencies.service

import com.devspace.fairshareapi.BaseIntegrationTest
import com.github.benmanes.caffeine.cache.Cache
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.cache.CacheManager
import org.springframework.cache.caffeine.CaffeineCache
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.web.client.RestClient
import org.springframework.web.client.body
import java.math.BigDecimal
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneOffset

/** How long each kind of exchange-rate answer is kept, so the provider is asked only when the answer can have changed. */
class ExchangeRateCachingIntegrationTest : BaseIntegrationTest() {
    @Autowired
    lateinit var exchangeRateService: ExchangeRateService

    @Autowired
    lateinit var cacheManager: CacheManager

    @MockitoBean
    lateinit var restClient: RestClient

    private val requestSpec: RestClient.RequestHeadersUriSpec<*> = mock()
    private val today: LocalDate = LocalDate.now(ZoneOffset.UTC)

    @BeforeEach
    fun provider() {
        val responseSpec: RestClient.ResponseSpec = mock()
        whenever(restClient.get()).thenReturn(requestSpec)
        whenever(requestSpec.uri(any<String>())).thenReturn(requestSpec)
        whenever(requestSpec.retrieve()).thenReturn(responseSpec)
        whenever(responseSpec.hint(any(), any())).thenReturn(responseSpec)
        whenever(responseSpec.body<ExchangeRateCacheService.ProviderAPIResponse>())
            .thenReturn(
                ExchangeRateCacheService.ProviderAPIResponse(date = "2026-01-02", base = "EUR", quote = "GHS", rate = BigDecimal("16.4")),
            )
    }

    @AfterEach
    fun clear() = listOf("exchangeRates", "historicalRates").forEach { cacheManager.getCache(it)?.clear() }

    @Test
    fun `a past date's rate never changes, so it outlives the short-lived rate cache`() {
        val longAgo = today.minusDays(30)

        exchangeRateService.getRateOn("EUR", "GHS", longAgo)
        cacheManager.getCache("exchangeRates")!!.clear()
        exchangeRateService.getRateOn("EUR", "GHS", longAgo)

        verify(requestSpec, times(1)).uri(any<String>())
        assertThat(cacheManager.getCache("historicalRates")!!.get("EUR_GHS_$longAgo")).isNotNull()
    }

    @Test
    fun `a recent date may still be published or corrected, so it keeps the short lifetime`() {
        val yesterday = today.minusDays(1)

        exchangeRateService.getRateOn("EUR", "GHS", yesterday)

        assertThat(cacheManager.getCache("exchangeRates")!!.get("EUR_GHS_$yesterday")).isNotNull()
        assertThat(cacheManager.getCache("historicalRates")!!.get("EUR_GHS_$yesterday")).isNull()
    }

    @Test
    fun `each cache has its lifetime and a size limit`() {
        val rates = native("exchangeRates")
        assertThat(
            rates
                .policy()
                .expireAfterWrite()
                .get()
                .expiresAfter,
        ).isEqualTo(Duration.ofMinutes(20))
        assertThat(
            rates
                .policy()
                .eviction()
                .get()
                .maximum,
        ).isEqualTo(1_000)

        val history = native("historicalRates")
        assertThat(
            history
                .policy()
                .expireAfterWrite()
                .get()
                .expiresAfter,
        ).isEqualTo(Duration.ofDays(30))
        assertThat(
            history
                .policy()
                .eviction()
                .get()
                .maximum,
        ).isEqualTo(10_000)

        val currencies = native("supportedCurrencies")
        assertThat(
            currencies
                .policy()
                .expireAfterWrite()
                .get()
                .expiresAfter,
        ).isEqualTo(Duration.ofHours(24))
    }

    private fun native(name: String): Cache<Any, Any> = (cacheManager.getCache(name) as CaffeineCache).nativeCache
}
