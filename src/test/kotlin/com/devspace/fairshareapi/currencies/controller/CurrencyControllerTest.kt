package com.devspace.fairshareapi.currencies.controller

import com.devspace.fairshareapi.currencies.dto.Currency
import com.devspace.fairshareapi.currencies.service.ExchangeRateService
import com.devspace.fairshareapi.shared.exception.GlobalExceptionHandler
import com.devspace.fairshareapi.users.security.KnownTokens
import com.devspace.fairshareapi.users.service.IdentitySyncService
import org.junit.jupiter.api.Test
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.core.annotation.Order
import org.springframework.http.MediaType
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
import org.springframework.security.web.SecurityFilterChain
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import java.time.LocalDate

@WebMvcTest(controllers = [CurrencyController::class])
@AutoConfigureMockMvc(addFilters = false)
@Import(GlobalExceptionHandler::class, KnownTokens::class, CurrencyControllerTest.TestSecurityConfig::class)
class CurrencyControllerTest {
    @Autowired
    lateinit var mockMvc: MockMvc

    @MockitoBean
    lateinit var currencyService: ExchangeRateService

    @MockitoBean
    lateinit var identitySyncService: IdentitySyncService

    @EnableWebSecurity
    class TestSecurityConfig {
        @Bean
        @Order(1)
        fun testSecurityFilterChain(http: HttpSecurity): SecurityFilterChain =
            http
                .securityMatcher("/api/v1/currencies/**")
                .csrf { it.disable() }
                .authorizeHttpRequests { it.anyRequest().permitAll() }
                .build()
    }

    @Test
    fun `getSupportedCurrencies returns 200 with currency list`() {
        val currencies =
            listOf(
                Currency(code = "USD", name = "US Dollar", endDate = LocalDate.now(), decimals = 2),
                Currency(code = "GHS", name = "Ghanaian Cedi", endDate = LocalDate.now(), decimals = 2),
            )
        whenever(currencyService.getSupportedCurrencies()).thenReturn(currencies)

        mockMvc
            .get("/api/v1/currencies/supported") {
                accept(MediaType.APPLICATION_JSON)
            }.andExpect {
                status { isOk() }
                content { contentType(MediaType.APPLICATION_JSON) }
                jsonPath("$[0].code") { value("USD") }
                jsonPath("$[0].name") { value("US Dollar") }
                jsonPath("$[0].endDate") { value(LocalDate.now().toString()) }
                jsonPath("$[1].code") { value("GHS") }
                jsonPath("$").isArray()
            }
    }

    @Test
    fun `getSupportedCurrencies returns empty list when none configured`() {
        whenever(currencyService.getSupportedCurrencies()).thenReturn(emptyList())

        mockMvc
            .get("/api/v1/currencies/supported") {
                accept(MediaType.APPLICATION_JSON)
            }.andExpect {
                status { isOk() }
                jsonPath("$") { isArray() }
                jsonPath("$.length()") { value(0) }
            }
    }
}
