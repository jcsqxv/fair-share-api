package com.devspace.fairshareapi.users.controller

import com.devspace.fairshareapi.shared.exception.BusinessRuleException
import com.devspace.fairshareapi.shared.exception.GlobalExceptionHandler
import com.devspace.fairshareapi.users.dto.UserDetailDTO
import com.devspace.fairshareapi.users.security.KnownTokens
import com.devspace.fairshareapi.users.service.AccountDeletionService
import com.devspace.fairshareapi.users.service.IdentitySyncService
import com.devspace.fairshareapi.users.service.UserService
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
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
import org.springframework.test.web.servlet.patch
import java.time.Instant
import java.util.UUID

@WebMvcTest(controllers = [UserController::class])
@AutoConfigureMockMvc(addFilters = false)
@Import(GlobalExceptionHandler::class, KnownTokens::class, UserControllerTest.TestSecurityConfig::class)
class UserControllerTest {
    @Autowired
    lateinit var mockMvc: MockMvc

    @MockitoBean
    lateinit var userService: UserService

    @MockitoBean
    lateinit var identitySyncService: IdentitySyncService

    @MockitoBean
    lateinit var accountDeletionService: AccountDeletionService

    @EnableWebSecurity
    class TestSecurityConfig {
        @Bean
        @Order(1)
        fun testSecurityFilterChain(http: HttpSecurity): SecurityFilterChain =
            http
                .securityMatcher("/api/v1/account/**")
                .csrf { it.disable() }
                .authorizeHttpRequests { it.anyRequest().permitAll() }
                .build()
    }

    @Test
    fun `GET account returns 200 with user detail`() {
        whenever(userService.getAccountDetails()).thenReturn(buildUserDetailDTO())

        mockMvc
            .get("/api/v1/account") {
                accept(MediaType.APPLICATION_JSON)
            }.andExpect {
                status { isOk() }
                jsonPath("$.id") { exists() }
                jsonPath("$.email") { value("test@example.com") }
                jsonPath("$.displayName") { value("Test User") }
                jsonPath("$.defaultCurrency") { value("USD") }
                jsonPath("$.linkedProviders") { isArray() }
            }
    }

    @Test
    fun `PATCH account returns 200 with updated user detail`() {
        whenever(userService.updateAccount(any())).thenReturn(buildUserDetailDTO(displayName = "Updated Name"))

        mockMvc
            .patch("/api/v1/account") {
                contentType = MediaType.APPLICATION_JSON
                content = """{"displayName":"Updated Name"}"""
            }.andExpect {
                status { isOk() }
                jsonPath("$.displayName") { value("Updated Name") }
            }
    }

    @Test
    fun `PATCH account returns 400 for invalid currency code format`() {
        mockMvc
            .patch("/api/v1/account") {
                contentType = MediaType.APPLICATION_JSON
                content = """{"defaultCurrency":"INVALID"}"""
            }.andExpect {
                status { isBadRequest() }
                jsonPath("$.error.code") { value("VALIDATION_ERROR") }
            }
    }

    @Test
    fun `PATCH account returns 400 for unsupported currency`() {
        whenever(userService.updateAccount(any()))
            .thenThrow(BusinessRuleException("Currency not supported"))

        mockMvc
            .patch("/api/v1/account") {
                contentType = MediaType.APPLICATION_JSON
                content = """{"defaultCurrency":"xyz"}"""
            }.andExpect {
                status { isBadRequest() }
                jsonPath("$.error.code") { value("BUSINESS_RULE_VIOLATION") }
            }
    }

    private fun buildUserDetailDTO(displayName: String = "Test User") =
        UserDetailDTO(
            id = UUID.randomUUID(),
            email = "test@example.com",
            displayName = displayName,
            avatarUrl = null,
            defaultCurrency = "USD",
            createdAt = Instant.now(),
            linkedProviders = emptySet(),
        )
}
