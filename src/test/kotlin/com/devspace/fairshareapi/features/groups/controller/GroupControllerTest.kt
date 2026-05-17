package com.devspace.fairshareapi.features.groups.controller

import com.devspace.fairshareapi.core.exception.*
import com.devspace.fairshareapi.core.security.jwt.JwtAuthenticationFilter
import com.devspace.fairshareapi.features.account.dto.UserSummaryDTO
import com.devspace.fairshareapi.features.groups.domain.GroupStatus
import com.devspace.fairshareapi.features.groups.domain.InvitationStatus
import com.devspace.fairshareapi.features.groups.dto.GroupDetailDTO
import com.devspace.fairshareapi.features.groups.dto.GroupSummaryDTO
import com.devspace.fairshareapi.features.groups.dto.InvitationDTO
import com.devspace.fairshareapi.features.groups.service.GroupService
import com.devspace.fairshareapi.features.groups.service.InvitationService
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
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.patch
import org.springframework.test.web.servlet.post
import java.math.BigDecimal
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

    @MockitoBean
    lateinit var invitationService: InvitationService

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
    @Test
    fun `GET groups returns 200 with list of group summaries`() {
        whenever(groupService.getGroups()).thenReturn(listOf(buildGroupSummaryDTO()))

        mockMvc.get("/api/v1/groups") {
            accept(MediaType.APPLICATION_JSON)
        }.andExpect {
            status { isOk() }
            jsonPath("$") { isArray() }
            jsonPath("$[0].id") { exists() }
            jsonPath("$[0].name") { value("Test Group") }
            jsonPath("$[0].memberCount") { value(2) }
        }
    }

    @Test
    fun `GET groups returns 200 with empty list when no groups`() {
        whenever(groupService.getGroups()).thenReturn(emptyList())

        mockMvc.get("/api/v1/groups") {
            accept(MediaType.APPLICATION_JSON)
        }.andExpect {
            status { isOk() }
            jsonPath("$") { isArray() }
            jsonPath("$.length()") { value(0) }
        }
    }

    @Test
    fun `GET group by id returns 200 with group detail`() {
        val groupId = UUID.randomUUID()
        whenever(groupService.getGroup(groupId)).thenReturn(buildGroupDetailDTO(groupId))

        mockMvc.get("/api/v1/groups/$groupId") {
            accept(MediaType.APPLICATION_JSON)
        }.andExpect {
            status { isOk() }
            jsonPath("$.id") { value(groupId.toString()) }
            jsonPath("$.name") { value("Test Group") }
        }
    }

    @Test
    fun `GET group by id returns 400 for invalid group id`() {
        mockMvc.get("/api/v1/groups/invalid-group-id") {
            accept(MediaType.APPLICATION_JSON)
        }.andExpect {
            status { isBadRequest() }
        }
    }

    @Test
    fun `GET group by id returns 404 for non-member`() {
        val groupId = UUID.randomUUID()
        whenever(groupService.getGroup(groupId)).thenThrow(GroupNotFoundException())

        mockMvc.get("/api/v1/groups/$groupId") {
            accept(MediaType.APPLICATION_JSON)
        }.andExpect {
            status { isNotFound() }
            jsonPath("$.error.code") { value("GROUP_NOT_FOUND") }
        }
    }
    @Test
    fun `PATCH group returns 200 with updated group detail`() {
        val groupId = UUID.randomUUID()
        whenever(groupService.updateGroupInfo(any(), any())).thenReturn(buildGroupDetailDTO(groupId))

        mockMvc.patch("/api/v1/groups/$groupId") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"name":"Updated Name"}"""
        }.andExpect {
            status { isOk() }
            jsonPath("$.id") { value(groupId.toString()) }
        }
    }

    @Test
    fun `PATCH group returns 403 for non-admin caller`() {
        val groupId = UUID.randomUUID()
        whenever(groupService.updateGroupInfo(any(), any())).thenThrow(AccessDeniedException())

        mockMvc.patch("/api/v1/groups/$groupId") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"name":"Updated Name"}"""
        }.andExpect {
            status { isForbidden() }
            jsonPath("$.error.code") { value("ACCESS_DENIED") }
        }
    }

    @Test
    fun `PATCH group returns 400 for archived group`() {
        val groupId = UUID.randomUUID()
        whenever(groupService.updateGroupInfo(any(), any())).thenThrow(BusinessRuleException("Invalid group status"))

        mockMvc.patch("/api/v1/groups/$groupId") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"name":"Updated Name"}"""
        }.andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("BUSINESS_RULE_VIOLATION") }
        }
    }

    @Test
    fun `PATCH group returns 404 for non-member`() {
        val groupId = UUID.randomUUID()
        whenever(groupService.updateGroupInfo(any(), any())).thenThrow(GroupNotFoundException())

        mockMvc.patch("/api/v1/groups/$groupId") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"name":"Updated Name"}"""
        }.andExpect {
            status { isNotFound() }
            jsonPath("$.error.code") { value("GROUP_NOT_FOUND") }
        }
    }

    @Test
    fun `POST archive returns 200 with archived group`() {
        val groupId = UUID.randomUUID()
        whenever(groupService.archiveGroup(groupId)).thenReturn(buildGroupDetailDTO(groupId, GroupStatus.ARCHIVED))

        mockMvc.post("/api/v1/groups/$groupId/archive") {
            contentType = MediaType.APPLICATION_JSON
        }.andExpect {
            status { isOk() }
            jsonPath("$.status") { value("ARCHIVED") }
        }
    }

    @Test
    fun `POST archive returns 403 for non-admin caller`() {
        val groupId = UUID.randomUUID()
        whenever(groupService.archiveGroup(groupId)).thenThrow(AccessDeniedException())

        mockMvc.post("/api/v1/groups/$groupId/archive") {
            contentType = MediaType.APPLICATION_JSON
        }.andExpect {
            status { isForbidden() }
            jsonPath("$.error.code") { value("ACCESS_DENIED") }
        }
    }

    @Test
    fun `POST reactivate returns 200 with active group`() {
        val groupId = UUID.randomUUID()
        whenever(groupService.reactivateGroup(groupId)).thenReturn(buildGroupDetailDTO(groupId, GroupStatus.ACTIVE))

        mockMvc.post("/api/v1/groups/$groupId/reactivate") {
            contentType = MediaType.APPLICATION_JSON
        }.andExpect {
            status { isOk() }
            jsonPath("$.status") { value("ACTIVE") }
        }
    }

    @Test
    fun `POST reactivate returns 403 for non-admin caller`() {
        val groupId = UUID.randomUUID()
        whenever(groupService.reactivateGroup(groupId)).thenThrow(AccessDeniedException())

        mockMvc.post("/api/v1/groups/$groupId/reactivate") {
            contentType = MediaType.APPLICATION_JSON
        }.andExpect {
            status { isForbidden() }
            jsonPath("$.error.code") { value("ACCESS_DENIED") }
        }
    }

    @Test
    fun `POST invitations returns 201 with invitation summary`() {
        val groupId = UUID.randomUUID()
        whenever(invitationService.inviteMember(any(), any())).thenReturn(buildInvitationDTO(groupId))

        mockMvc.post("/api/v1/groups/$groupId/invitations") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"email":"invitee@example.com"}"""
        }.andExpect {
            status { isCreated() }
            jsonPath("$.groupId") { value(groupId.toString()) }
            jsonPath("$.invitedEmail") { value("invitee@example.com") }
            jsonPath("$.status") { value("PENDING") }
        }
    }

    @Test
    fun `POST invitations returns 400 for invalid email`() {
        val groupId = UUID.randomUUID()

        mockMvc.post("/api/v1/groups/$groupId/invitations") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"email":"not-an-email"}"""
        }.andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("VALIDATION_ERROR") }
        }
    }

    @Test
    fun `POST invitations returns 403 for non-admin caller`() {
        val groupId = UUID.randomUUID()
        whenever(invitationService.inviteMember(any(), any())).thenThrow(AccessDeniedException())

        mockMvc.post("/api/v1/groups/$groupId/invitations") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"email":"invitee@example.com"}"""
        }.andExpect {
            status { isForbidden() }
            jsonPath("$.error.code") { value("ACCESS_DENIED") }
        }
    }

    @Test
    fun `POST invitations returns 404 for non-member caller`() {
        val groupId = UUID.randomUUID()
        whenever(invitationService.inviteMember(any(), any())).thenThrow(MemberNotFoundException())

        mockMvc.post("/api/v1/groups/$groupId/invitations") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"email":"invitee@example.com"}"""
        }.andExpect {
            status { isNotFound() }
            jsonPath("$.error.code") { value("MEMBER_NOT_FOUND") }
        }
    }

    @Test
    fun `POST invitations returns 400 for archived group`() {
        val groupId = UUID.randomUUID()
        whenever(invitationService.inviteMember(any(), any())).thenThrow(BusinessRuleException("Group is not ACTIVE"))

        mockMvc.post("/api/v1/groups/$groupId/invitations") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"email":"invitee@example.com"}"""
        }.andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("BUSINESS_RULE_VIOLATION") }
        }
    }

    @Test
    fun `POST invitations returns 409 when invitee is already a member`() {
        val groupId = UUID.randomUUID()
        whenever(invitationService.inviteMember(any(), any())).thenThrow(MemberAlreadyExistsException())

        mockMvc.post("/api/v1/groups/$groupId/invitations") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"email":"invitee@example.com"}"""
        }.andExpect {
            status { isConflict() }
            jsonPath("$.error.code") { value("MEMBER_ALREADY_EXISTS") }
        }
    }

    @Test
    fun `POST invitations returns 409 when pending invitation already exists`() {
        val groupId = UUID.randomUUID()
        whenever(invitationService.inviteMember(any(), any())).thenThrow(PendingInvitationException())

        mockMvc.post("/api/v1/groups/$groupId/invitations") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"email":"invitee@example.com"}"""
        }.andExpect {
            status { isConflict() }
            jsonPath("$.error.code") { value("PENDING_INVITATION") }
        }
    }

    private fun buildGroupSummaryDTO() = GroupSummaryDTO(
        id = UUID.randomUUID(),
        name = "Test Group",
        description = null,
        currency = "USD",
        status = GroupStatus.ACTIVE,
        memberCount = 2,
        yourBalance = BigDecimal.ZERO,
        createdAt = Instant.now()
    )

    private fun buildGroupDetailDTO(id: UUID = UUID.randomUUID(), status: GroupStatus = GroupStatus.ACTIVE) = GroupDetailDTO(
        id = id,
        name = "Test Group",
        description = null,
        currency = "USD",
        status = status,
        endDate = null,
        inviteCode = "ABC123",
        inviteLinkToken = UUID.randomUUID().toString(),
        members = emptyList(),
        balances = null,
        createdBy = UserSummaryDTO(UUID.randomUUID(), "Test User", null),
        createdAt = Instant.now(),
        updatedAt = Instant.now()
    )

    private fun buildInvitationDTO(groupId: UUID = UUID.randomUUID(), invitedEmail: String = "invitee@example.com") = InvitationDTO(
        id = UUID.randomUUID(),
        groupId = groupId,
        invitedEmail = invitedEmail,
        invitedBy = UserSummaryDTO(UUID.randomUUID(), "Test User", "http://avatar.jpg"),
        status = InvitationStatus.PENDING,
        expiresAt = Instant.now(),
        createdAt = Instant.now(),
    )
}
