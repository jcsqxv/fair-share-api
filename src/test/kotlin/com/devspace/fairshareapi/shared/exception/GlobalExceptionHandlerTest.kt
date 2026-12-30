package com.devspace.fairshareapi.shared.exception

import com.devspace.fairshareapi.groups.service.GroupService
import com.devspace.fairshareapi.users.security.KnownTokens
import com.devspace.fairshareapi.users.service.IdentitySyncService
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.TestConfiguration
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
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@WebMvcTest(controllers = [GlobalExceptionHandlerTest.TestController::class])
@Import(
    GlobalExceptionHandler::class,
    KnownTokens::class,
    GlobalExceptionHandlerTest.TestSecurityConfig::class,
    // Spring Boot 4.2 no longer scans controllers nested in test classes.
    GlobalExceptionHandlerTest.TestController::class,
)
class GlobalExceptionHandlerTest {
    @Autowired
    lateinit var mockMvc: MockMvc

    @MockitoBean
    lateinit var groupService: GroupService

    @MockitoBean
    lateinit var identitySyncService: IdentitySyncService

    @RestController
    @RequestMapping("/test")
    class TestController {
        val testId = java.util.UUID.fromString("123e4567-e89b-12d3-a456-426614174000")

        @GetMapping("/not-found")
        fun notFound(): String = throw GroupNotFoundException(testId)

        @GetMapping("/business-rule")
        fun businessRule(): String = throw BusinessRuleException(message = "Cannot perform this action")

        @GetMapping("/invalid-token")
        fun invalidToken(): String = throw InvalidTokenException("Token is invalid")

        @GetMapping("/unhandled")
        fun unhandled(): String = throw RuntimeException("Something went wrong")
    }

    @TestConfiguration
    @EnableWebSecurity
    class TestSecurityConfig {
        @Bean
        @Order(1)
        fun testSecurityFilterChain(http: HttpSecurity): SecurityFilterChain =
            http
                .securityMatcher("/test/**")
                .csrf { it.disable() }
                .authorizeHttpRequests { it.anyRequest().permitAll() }
                .build()
    }

    @Test
    fun `GroupNotFoundException returns 404 with GROUP_NOT_FOUND code`() {
        mockMvc
            .get("/test/not-found") {
                accept(MediaType.APPLICATION_JSON)
            }.andExpect {
                status { isNotFound() }
                content { contentType(MediaType.APPLICATION_JSON) }
                jsonPath("$.error.code") { value("GROUP_NOT_FOUND") }
                jsonPath("$.error.message") { value("Group with ID 123e4567-e89b-12d3-a456-426614174000 not found") }
            }
    }

    @Test
    fun `BusinessRuleException returns 400 with BUSINESS_RULE_VIOLATION code`() {
        mockMvc
            .get("/test/business-rule") {
                accept(MediaType.APPLICATION_JSON)
            }.andExpect {
                status { isBadRequest() }
                jsonPath("$.error.code") { value("BUSINESS_RULE_VIOLATION") }
            }
    }

    @Test
    fun `InvalidTokenException returns 401 with UNAUTHORIZED code`() {
        mockMvc
            .get("/test/invalid-token") {
                accept(MediaType.APPLICATION_JSON)
            }.andExpect {
                status { isUnauthorized() }
                jsonPath("$.error.code") { value("UNAUTHORIZED") }
            }
    }

    @Test
    fun `unhandled exception returns 500 with INTERNAL_SERVER_ERROR code`() {
        mockMvc
            .get("/test/unhandled") {
                accept(MediaType.APPLICATION_JSON)
            }.andExpect {
                status { isInternalServerError() }
                jsonPath("$.error.code") { value("INTERNAL_SERVER_ERROR") }
            }
    }
}
