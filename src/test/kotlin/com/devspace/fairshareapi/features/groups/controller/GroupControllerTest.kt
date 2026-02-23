package com.devspace.fairshareapi.features.groups.controller

import com.devspace.fairshareapi.core.exception.BusinessRuleException
import com.devspace.fairshareapi.core.exception.GlobalExceptionHandler
import com.devspace.fairshareapi.core.security.jwt.JwtAuthenticationFilter
import com.devspace.fairshareapi.features.account.dto.UserSummaryDTO
import com.devspace.fairshareapi.features.groups.domain.GroupStatus
import com.devspace.fairshareapi.features.groups.dto.GroupDetailDTO
import com.devspace.fairshareapi.features.groups.service.GroupService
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
import java.time.Instant
import java.util.*

@WebMvcTest(
    controllers = [GroupController::class],
    excludeFilters = [ComponentScan.Filter(
        type = FilterType.ASSIGNABLE_TYPE,
        classes = [JwtAuthenticationFilter::class]
    )]
)
@AutoConfigureMockMvc(addFilters = false)
@Import(GlobalExceptionHandler::class, GroupControllerTest.TestSecurityConfig::class)
class GroupControllerTest {

    @Autowired
    lateinit var mockMvc: MockMvc

    @MockitoBean
    lateinit var groupService: GroupService

    @EnableWebSecurity
    class TestSecurityConfig {
        @Bean
        @Order(1)
        fun testSecurityFilterChain(http: HttpSecurity): SecurityFilterChain {
            return http
                .securityMatcher("/api/v1/groups/**")
                .csrf { it.disable() }
                .authorizeHttpRequests { it.anyRequest().permitAll() }
                .build()
        }
    }

    @Test
    fun `POST groups returns 201 with group detail`() {
        whenever(groupService.createGroup(any())).thenReturn(buildGroupDetailDTO())

        mockMvc.post("/api/v1/groups") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"name":"Test Group","currency":"USD"}"""
        }.andExpect {
            status { isCreated() }
            jsonPath("$.id") { exists() }
            jsonPath("$.name") { value("Test Group") }
            jsonPath("$.currency") { value("USD") }
            jsonPath("$.status") { value("ACTIVE") }
        }
    }

    @Test
    fun `POST groups returns 400 for invalid request`() {
        mockMvc.post("/api/v1/groups") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"name":"","currency":"USD"}"""
        }.andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("VALIDATION_ERROR") }
        }
    }

    @Test
    fun `POST groups returns 400 for unsupported currency`() {
        whenever(groupService.createGroup(any())).thenThrow(BusinessRuleException("Currency not supported"))

        mockMvc.post("/api/v1/groups") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"name":"Test Group","currency":"XYZ"}"""
        }.andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("BUSINESS_RULE_VIOLATION") }
        }
    }

    private fun buildGroupDetailDTO() = GroupDetailDTO(
        id = UUID.randomUUID(),
        name = "Test Group",
        description = null,
        currency = "USD",
        status = GroupStatus.ACTIVE,
        endDate = null,
        inviteCode = "ABC123",
        members = emptyList(),
        balances = null,
        createdBy = UserSummaryDTO(UUID.randomUUID(), "Test User", null),
        createdAt = Instant.now(),
        updatedAt = Instant.now()
    )
}
