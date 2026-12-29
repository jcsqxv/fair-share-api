package com.devspace.fairshareapi.groups.controller

import com.devspace.fairshareapi.groups.domain.GroupStatus
import com.devspace.fairshareapi.groups.domain.InviteCodeDuration
import com.devspace.fairshareapi.groups.dto.GroupDetailDTO
import com.devspace.fairshareapi.groups.dto.GroupInviteDTO
import com.devspace.fairshareapi.groups.dto.GroupInviteEntryDTO
import com.devspace.fairshareapi.groups.dto.JoinResult
import com.devspace.fairshareapi.groups.service.GroupInviteService
import com.devspace.fairshareapi.shared.exception.GlobalExceptionHandler
import com.devspace.fairshareapi.shared.exception.InviteNotFoundException
import com.devspace.fairshareapi.shared.exception.UnauthorizedException
import com.devspace.fairshareapi.users.dto.UserSummaryDTO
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
import org.springframework.test.web.servlet.post
import java.time.Instant
import java.util.UUID

@WebMvcTest(controllers = [GroupInviteController::class])
@AutoConfigureMockMvc(addFilters = false)
@Import(GlobalExceptionHandler::class, KnownTokens::class, GroupInviteControllerTest.TestSecurityConfig::class)
class GroupInviteControllerTest {
    @Autowired
    lateinit var mockMvc: MockMvc

    @MockitoBean
    lateinit var groupInviteService: GroupInviteService

    @MockitoBean
    lateinit var identitySyncService: IdentitySyncService

    @EnableWebSecurity
    class TestSecurityConfig {
        @Bean
        @Order(1)
        fun testSecurityFilterChain(http: HttpSecurity): SecurityFilterChain =
            http
                .securityMatcher("/api/v1/groups/**")
                .csrf { it.disable() }
                .authorizeHttpRequests { it.anyRequest().permitAll() }
                .build()
    }

    @Test
    fun `GET invites returns 200 with list of invites`() {
        val groupId = UUID.randomUUID()
        whenever(groupInviteService.getInvites(groupId)).thenReturn(GroupInviteDTO(listOf(buildGroupInviteEntryDTO())))

        mockMvc
            .get("/api/v1/groups/$groupId/invites") {
                accept(MediaType.APPLICATION_JSON)
            }.andExpect {
                status { isOk() }
                jsonPath("$.links") { isArray() }
                jsonPath("$.links[0].url") { value("http://localhost:3000/join/test-code") }
                jsonPath("$.links[0].duration") { value("ONE_DAY") }
            }
    }

    @Test
    fun `GET invites returns 403 for non-admin`() {
        val groupId = UUID.randomUUID()
        whenever(
            groupInviteService.getInvites(groupId),
        ).thenThrow(UnauthorizedException("Admin access required to manage invites."))

        mockMvc
            .get("/api/v1/groups/$groupId/invites") {
                accept(MediaType.APPLICATION_JSON)
            }.andExpect {
                status { isForbidden() }
                jsonPath("$.error.code") { value("ACCESS_DENIED") }
            }
    }

    @Test
    fun `POST activate invite returns 200 with active invite`() {
        val groupId = UUID.randomUUID()
        whenever(
            groupInviteService.activate(groupId, InviteCodeDuration.ONE_DAY),
        ).thenReturn(buildGroupInviteEntryDTO())

        mockMvc
            .post("/api/v1/groups/$groupId/invites/activate") {
                contentType = MediaType.APPLICATION_JSON
                content = """{"duration":"ONE_DAY"}"""
            }.andExpect {
                status { isOk() }
                jsonPath("$.url") { value("http://localhost:3000/join/test-code") }
                jsonPath("$.active") { value(true) }
            }
    }

    @Test
    fun `POST deactivate invite returns 200 with deactivated invite`() {
        val groupId = UUID.randomUUID()
        whenever(
            groupInviteService.deactivate(groupId, InviteCodeDuration.ONE_DAY),
        ).thenReturn(buildGroupInviteEntryDTO(active = false))

        mockMvc
            .post("/api/v1/groups/$groupId/invites/deactivate") {
                contentType = MediaType.APPLICATION_JSON
                content = """{"duration":"ONE_DAY"}"""
            }.andExpect {
                status { isOk() }
                jsonPath("$.active") { value(false) }
            }
    }

    @Test
    fun `POST deactivate invite returns 404 if invite not found`() {
        val groupId = UUID.randomUUID()
        whenever(
            groupInviteService.deactivate(groupId, InviteCodeDuration.ONE_DAY),
        ).thenThrow(InviteNotFoundException("There is no active invite of this duration."))

        mockMvc
            .post("/api/v1/groups/$groupId/invites/deactivate") {
                contentType = MediaType.APPLICATION_JSON
                content = """{"duration":"ONE_DAY"}"""
            }.andExpect {
                status { isNotFound() }
                jsonPath("$.error.code") { value("INVITE_NOT_FOUND") }
            }
    }

    @Test
    fun `POST join returns 200 with group detail on successful join`() {
        val groupId = UUID.randomUUID()
        whenever(groupInviteService.join("test-code")).thenReturn(JoinResult.Joined(buildGroupDetailDTO(groupId)))

        mockMvc
            .post("/api/v1/groups/join") {
                contentType = MediaType.APPLICATION_JSON
                content = """{"code":"test-code"}"""
            }.andExpect {
                status { isOk() }
                jsonPath("$.id") { value(groupId.toString()) }
                jsonPath("$.name") { value("Test Group") }
            }
    }

    @Test
    fun `POST join returns 404 for invalid code`() {
        whenever(groupInviteService.join("bad-code")).thenThrow(InviteNotFoundException())

        mockMvc
            .post("/api/v1/groups/join") {
                contentType = MediaType.APPLICATION_JSON
                content = """{"code":"bad-code"}"""
            }.andExpect {
                status { isNotFound() }
                jsonPath("$.error.code") { value("INVITE_NOT_FOUND") }
            }
    }

    // Helpers

    private fun buildGroupInviteEntryDTO(active: Boolean = true) =
        GroupInviteEntryDTO(
            duration = InviteCodeDuration.ONE_DAY,
            url = "http://localhost:3000/join/test-code",
            expiresAt = Instant.now().plusSeconds(86400),
            useCount = 0,
            active = active,
            effectivelyActive = active,
            createdBy =
                UserSummaryDTO(
                    id = UUID.randomUUID(),
                    displayName = "Creator",
                    avatarUrl = null,
                ),
            createdAt = Instant.now(),
        )

    private fun buildGroupDetailDTO(
        id: UUID = UUID.randomUUID(),
        status: GroupStatus = GroupStatus.ACTIVE,
    ) = GroupDetailDTO(
        id = id,
        name = "Test Group",
        description = null,
        currency = "USD",
        status = status,
        endDate = null,
        members = emptyList(),
        activeMembers = emptyList(),
        createdAt = Instant.now(),
        updatedAt = Instant.now(),
        createdBy =
            UserSummaryDTO(
                id = UUID.randomUUID(),
                displayName = "Creator User",
                avatarUrl = null,
            ),
    )
}
