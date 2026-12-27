package com.devspace.fairshareapi.currencies.service

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.devspace.fairshareapi.currencies.controller.CurrencyController
import com.devspace.fairshareapi.shared.exception.ServiceUnavailableException
import com.sun.net.httpserver.HttpServer
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.slf4j.LoggerFactory
import org.springframework.cache.support.NoOpCacheManager
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.client.RestClient
import java.io.File
import java.math.BigDecimal
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.Properties

/**
 * Runs [ExchangeRateCacheService] against a local server that replays real
 * Frankfurter v2 responses (src/test/resources/fixtures/frankfurter), so a
 * change in the provider's format, or a code change that no longer matches
 * it, fails here instead of in production.
 */
class ExchangeRateProviderContractTest {
    private val server: HttpServer =
        HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply { start() }
    private val baseUrl = "http://localhost:${server.address.port}/v2"
    private val service = ExchangeRateCacheService(RestClient.create(), baseUrl)

    @AfterEach
    fun stopServer() = server.stop(0)

    private fun fixture(name: String) = javaClass.getResource("/fixtures/frankfurter/$name")!!.readText()

    private fun respond(
        path: String,
        status: Int,
        body: String,
    ) {
        server.createContext("/v2$path") { exchange ->
            val bytes = body.toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
    }

    @Test
    fun `supported currencies parse the v2 list, including entries with null fields`() {
        // BTC has "iso_numeric": null, which used to break parsing of the whole list.
        respond("/currencies", 200, fixture("v2-currencies.json"))

        val currencies = service.fetchSupportedCurrencies()

        assertThat(currencies.map { it.code }).contains("USD", "EUR", "GHS")
        assertThat(currencies.first { it.code == "GHS" }.name).isEqualTo("Ghanaian Cedi")
    }

    @Test
    fun `supported currencies keep only those the money code can convert`() {
        // Fixture: USD, EUR, GHS (usable); BTC (crypto); XAU (metal);
        // GGP (unknown to java.util.Currency); XDR (no defined minor units).
        respond("/currencies", 200, fixture("v2-currencies.json"))

        val codes = service.fetchSupportedCurrencies().map { it.code }

        assertThat(codes).containsExactlyInAnyOrder("USD", "EUR", "GHS")
    }

    @Test
    fun `each currency says how many decimals the money code counts in, not the provider's own figure`() {
        // The provider gives HUF no decimals; java.util.Currency, which converts the amounts, gives it 2.
        respond("/currencies", 200, fixture("v2-currencies-decimals.json"))
        val controller = CurrencyController(ExchangeRateService(service, NoOpCacheManager()))

        MockMvcBuilders.standaloneSetup(controller).build().get("/api/v1/currencies/supported").andExpect {
            status { isOk() }
            jsonPath("$.length()") { value(5) }
            jsonPath("$[?(@.code == 'GHS')].decimals") { value(2) }
            jsonPath("$[?(@.code == 'HUF')].decimals") { value(2) }
            jsonPath("$[?(@.code == 'IQD')].decimals") { value(3) }
            jsonPath("$[?(@.code == 'JPY')].decimals") { value(0) }
            jsonPath("$[?(@.code == 'KWD')].decimals") { value(3) }
            jsonPath("$[?(@.code == 'GHS')].name") { value("Ghanaian Cedi") }
            jsonPath("$[?(@.code == 'GHS')].endDate") { value("2026-12-27") }
        }
    }

    @Test
    fun `conversion rate parses the v2 rate response`() {
        respond("/rate/USD/GHS", 200, fixture("v2-rate-usd-ghs.json"))

        val rate = service.getCachedConversionRate("USD", "GHS")

        assertThat(rate.baseCurrency).isEqualTo("USD")
        assertThat(rate.targetCurrency).isEqualTo("GHS")
        assertThat(rate.rate).isEqualByComparingTo(BigDecimal("11.8929"))
        assertThat(rate.stale).isFalse()
    }

    @Test
    fun `provider error on currencies is reported as service unavailable`() {
        respond("/currencies", 500, """{"message": "boom"}""")

        assertThrows<ServiceUnavailableException> { service.fetchSupportedCurrencies() }
    }

    @Test
    fun `empty currency list is reported as service unavailable so it is never cached`() {
        respond("/currencies", 200, "[]")

        assertThrows<ServiceUnavailableException> { service.fetchSupportedCurrencies() }
    }

    @Test
    fun `warns at startup when the provider url is not the v2 api`() {
        assertThat(warningsFor("https://api.frankfurter.dev/v1")).anyMatch { it.contains("v2") }
        assertThat(warningsFor("https://api.frankfurter.dev/v2")).isEmpty()
        assertThat(warningsFor("https://api.frankfurter.dev/v2/")).isEmpty()
    }

    private fun warningsFor(url: String): List<String> {
        val logger = LoggerFactory.getLogger(ExchangeRateCacheService::class.java) as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        logger.addAppender(appender)
        try {
            ExchangeRateCacheService(RestClient.create(), url)
        } finally {
            logger.detachAppender(appender)
        }
        return appender.list.filter { it.level == Level.WARN }.map { it.formattedMessage }
    }

    @Test
    fun `shipped configuration points at the v2 api`() {
        val properties = Properties().apply { File("src/main/resources/application.properties").reader().use { load(it) } }

        assertThat(properties.getProperty("app.exchange-rates.provider-url")).endsWith("/v2}")
    }
}
