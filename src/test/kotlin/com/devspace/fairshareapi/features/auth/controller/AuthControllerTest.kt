package com.devspace.fairshareapi.features.auth.controller

import com.devspace.fairshareapi.core.exception.GlobalExceptionHandler
import com.devspace.fairshareapi.core.exception.InvalidCredentialsException
import com.devspace.fairshareapi.core.exception.InvalidTokenException
import com.devspace.fairshareapi.core.exception.UserAlreadyExistsException
import com.devspace.fairshareapi.core.security.jwt.JwtAuthenticationFilter
import com.devspace.fairshareapi.features.account.dto.UserSummaryDTO
import com.devspace.fairshareapi.features.auth.dto.AuthResponse
import com.devspace.fairshareapi.features.auth.service.AuthService
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.ComponentScan
import org.springframework.context.annotation.FilterType
import org.springframework.context.annotation.Import
import org.springframework.core.annotation.Order
import org.springframework.http.MediaType
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
import org.springframework.security.web.SecurityFilterChain
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.post
import java.util.*

@WebMvcTest(
    controllers = [AuthController::class],
    excludeFilters = [ComponentScan.Filter(
        type = FilterType.ASSIGNABLE_TYPE,
        classes = [JwtAuthenticationFilter::class]
    )]
)
@AutoConfigureMockMvc(addFilters = false)
@Import(GlobalExceptionHandler::class, AuthControllerTest.TestSecurityConfig::class)
class AuthControllerTest {

    @Autowired
    lateinit var mockMvc: MockMvc

    @MockitoBean
    lateinit var authService: AuthService

    @EnableWebSecurity
    class TestSecurityConfig {
        @Bean
        @Order(1)
        fun testSecurityFilterChain(http: HttpSecurity): SecurityFilterChain {
            return http
                .securityMatcher("/api/v1/auth/**")
                .csrf { it.disable() }
                .authorizeHttpRequests { it.anyRequest().permitAll() }
                .build()
        }
    }

    @Test
    fun `register returns 201 with auth response`() {
        whenever(authService.register(any())).thenReturn(buildAuthResponse())

        mockMvc.post("/api/v1/auth/register") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"email":"test@example.com","password":"Password1","displayName":"Test User"}"""
        }.andExpect {
            status { isCreated() }
            jsonPath("$.accessToken") { value("access-token") }
            jsonPath("$.refreshToken") { value("refresh-token") }
            jsonPath("$.user.id") { exists() }
        }
    }

    @Test
    fun `register returns 409 when email already exists`() {
        whenever(authService.register(any())).thenThrow(UserAlreadyExistsException())

        mockMvc.post("/api/v1/auth/register") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"email":"taken@example.com","password":"Password1","displayName":"Test User"}"""
        }.andExpect {
            status { isConflict() }
            jsonPath("$.error.code") { value("USER_ALREADY_EXISTS") }
        }
    }

    @Test
    fun `register returns 400 when request body is invalid`() {
        mockMvc.post("/api/v1/auth/register") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"email":"not-an-email","password":"weak","displayName":""}"""
        }.andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("VALIDATION_ERROR") }
        }
    }

    @Test
    fun `login returns 200 with auth response`() {
        whenever(authService.login(any())).thenReturn(buildAuthResponse())

        mockMvc.post("/api/v1/auth/login") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"email":"test@example.com","password":"Password1"}"""
        }.andExpect {
            status { isOk() }
            jsonPath("$.accessToken") { value("access-token") }
        }
    }

    @Test
    fun `login returns 401 for invalid credentials`() {
        whenever(authService.login(any())).thenThrow(InvalidCredentialsException("Invalid credentials"))

        mockMvc.post("/api/v1/auth/login") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"email":"test@example.com","password":"WrongPassword1"}"""
        }.andExpect {
            status { isUnauthorized() }
            jsonPath("$.error.code") { value("UNAUTHORIZED") }
        }
    }

    @Test
    fun `refresh returns 200 with auth response`() {
        whenever(authService.refresh(any())).thenReturn(buildAuthResponse())

        mockMvc.post("/api/v1/auth/refresh") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"refreshToken":"refresh-token"}"""
        }.andExpect {
            status { isOk() }
            jsonPath("$.accessToken") { value("access-token") }
            jsonPath("$.refreshToken") { value("refresh-token") }
        }
    }

    @Test
    fun `refresh returns 401 for invalid refresh token`() {
        whenever(authService.refresh(any())).thenThrow(InvalidTokenException("Invalid token"))

        mockMvc.post("/api/v1/auth/refresh") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"refreshToken":"refresh-token"}"""
        }.andExpect {
            status { isUnauthorized() }
            jsonPath("$.error.code") { value("UNAUTHORIZED") }
        }
    }

    @Test
    fun `logout returns 204 with no content`() {
        whenever(authService.logout(any())).then { }

        mockMvc.post("/api/v1/auth/logout") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"refreshToken":"refresh-token"}"""
        }.andExpect {
            status { isNoContent() }
        }
    }

    private fun buildAuthResponse() = AuthResponse(
        accessToken = "access-token",
        refreshToken = "refresh-token",
        expiresIn = 900L,
        user = UserSummaryDTO(
            id = UUID.randomUUID(),
            displayName = "Test User",
            avatarUrl = null
        )
    )
}
