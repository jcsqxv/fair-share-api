package com.devspace.fairshareapi.groups.controller

import com.devspace.fairshareapi.groups.domain.GroupStatus
import com.devspace.fairshareapi.groups.domain.MemberRole
import com.devspace.fairshareapi.groups.domain.MemberStatus
import com.devspace.fairshareapi.groups.dto.GroupDetailDTO
import com.devspace.fairshareapi.groups.dto.GroupMemberDTO
import com.devspace.fairshareapi.groups.dto.GroupSummaryDTO
import com.devspace.fairshareapi.groups.service.GroupService
import com.devspace.fairshareapi.shared.exception.AccessDeniedException
import com.devspace.fairshareapi.shared.exception.ArchivedGroupException
import com.devspace.fairshareapi.shared.exception.BusinessRuleException
import com.devspace.fairshareapi.shared.exception.GlobalExceptionHandler
import com.devspace.fairshareapi.shared.exception.GroupNotFoundException
import com.devspace.fairshareapi.users.dto.UserSummaryDTO
import com.devspace.fairshareapi.users.security.KnownTokens
import com.devspace.fairshareapi.users.service.IdentitySyncService
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doNothing
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.core.annotation.Order
import org.springframework.data.domain.PageImpl
import org.springframework.http.MediaType
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
import org.springframework.security.web.SecurityFilterChain
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.patch
import org.springframework.test.web.servlet.post
import java.time.Instant
import java.util.UUID

@WebMvcTest(controllers = [GroupController::class])
@AutoConfigureMockMvc(addFilters = false)
@Import(GlobalExceptionHandler::class, KnownTokens::class, GroupControllerTest.TestSecurityConfig::class)
class GroupControllerTest {
    @Autowired
    lateinit var mockMvc: MockMvc

    @MockitoBean
    lateinit var groupService: GroupService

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
    fun `POST groups returns 201 with group detail`() {
        whenever(groupService.createGroup(any())).thenReturn(buildGroupDetailDTO())

        mockMvc
            .post("/api/v1/groups") {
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
        mockMvc
            .post("/api/v1/groups") {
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

        mockMvc
            .post("/api/v1/groups") {
                contentType = MediaType.APPLICATION_JSON
                content = """{"name":"Test Group","currency":"XYZ"}"""
            }.andExpect {
                status { isBadRequest() }
                jsonPath("$.error.code") { value("BUSINESS_RULE_VIOLATION") }
            }
    }

    @Test
    fun `GET groups returns 200 with list of group summaries`() {
        whenever(groupService.getGroups(any(), any())).thenReturn(PageImpl(listOf(buildGroupSummaryDTO())))

        mockMvc
            .get("/api/v1/groups") {
                accept(MediaType.APPLICATION_JSON)
            }.andExpect {
                status { isOk() }
                jsonPath("$.content") { isArray() }
                jsonPath("$.content[0].id") { exists() }
                jsonPath("$.content[0].name") { value("Test Group") }
                jsonPath("$.content[0].activeMembers") { value(2) }
                jsonPath("$.content[0].yourBalance") { value(-250) }
            }
    }

    @Test
    fun `GET groups returns 200 with empty list when no groups`() {
        whenever(groupService.getGroups(any(), any())).thenReturn(PageImpl(emptyList()))

        mockMvc
            .get("/api/v1/groups") {
                accept(MediaType.APPLICATION_JSON)
            }.andExpect {
                status { isOk() }
                jsonPath("$.content") { isArray() }
                jsonPath("$.content.length()") { value(0) }
            }
    }

    @Test
    fun `GET group by id returns 200 with group detail`() {
        val groupId = UUID.randomUUID()
        whenever(groupService.getGroup(groupId)).thenReturn(buildGroupDetailDTO(groupId))

        mockMvc
            .get("/api/v1/groups/$groupId") {
                accept(MediaType.APPLICATION_JSON)
            }.andExpect {
                status { isOk() }
                jsonPath("$.id") { value(groupId.toString()) }
                jsonPath("$.name") { value("Test Group") }
            }
    }

    @Test
    fun `GET group by id returns 400 for invalid group id`() {
        mockMvc
            .get("/api/v1/groups/invalid-group-id") {
                accept(MediaType.APPLICATION_JSON)
            }.andExpect {
                status { isBadRequest() }
            }
    }

    @Test
    fun `GET group by id returns 404 for non-member`() {
        val groupId = UUID.randomUUID()
        whenever(groupService.getGroup(groupId)).thenThrow(GroupNotFoundException(groupId))

        mockMvc
            .get("/api/v1/groups/$groupId") {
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

        mockMvc
            .patch("/api/v1/groups/$groupId") {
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

        mockMvc
            .patch("/api/v1/groups/$groupId") {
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
        whenever(groupService.updateGroupInfo(any(), any())).thenThrow(ArchivedGroupException(groupId))

        mockMvc
            .patch("/api/v1/groups/$groupId") {
                contentType = MediaType.APPLICATION_JSON
                content = """{"name":"Updated Name"}"""
            }.andExpect {
                status { isBadRequest() }
                jsonPath("$.error.code") { value("ARCHIVED_GROUP") }
            }
    }

    @Test
    fun `PATCH group returns 404 for non-member`() {
        val groupId = UUID.randomUUID()
        whenever(groupService.updateGroupInfo(any(), any())).thenThrow(GroupNotFoundException(groupId))

        mockMvc
            .patch("/api/v1/groups/$groupId") {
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
        doNothing().whenever(groupService).archiveGroup(groupId)

        mockMvc
            .post("/api/v1/groups/$groupId/archive") {
                contentType = MediaType.APPLICATION_JSON
            }.andExpect {
                status { isNoContent() }
            }
    }

    @Test
    fun `POST archive returns 403 for non-admin caller`() {
        val groupId = UUID.randomUUID()
        whenever(groupService.archiveGroup(groupId)).thenThrow(AccessDeniedException())

        mockMvc
            .post("/api/v1/groups/$groupId/archive") {
                contentType = MediaType.APPLICATION_JSON
            }.andExpect {
                status { isForbidden() }
                jsonPath("$.error.code") { value("ACCESS_DENIED") }
            }
    }

    @Test
    fun `POST reactivate returns 200 with active group`() {
        val groupId = UUID.randomUUID()
        doNothing().whenever(groupService).reactivateGroup(groupId)

        mockMvc
            .post("/api/v1/groups/$groupId/reactivate") {
                contentType = MediaType.APPLICATION_JSON
            }.andExpect {
                status { isNoContent() }
            }
    }

    @Test
    fun `POST reactivate returns 403 for non-admin caller`() {
        val groupId = UUID.randomUUID()
        whenever(groupService.reactivateGroup(groupId)).thenThrow(AccessDeniedException())

        mockMvc
            .post("/api/v1/groups/$groupId/reactivate") {
                contentType = MediaType.APPLICATION_JSON
            }.andExpect {
                status { isForbidden() }
                jsonPath("$.error.code") { value("ACCESS_DENIED") }
            }
    }

    private fun buildGroupSummaryDTO() =
        GroupSummaryDTO(
            id = UUID.randomUUID(),
            name = "Test Group",
            description = null,
            currency = "USD",
            status = GroupStatus.ACTIVE,
            activeMembers = 2,
            yourBalance = -250,
            createdBy = UserSummaryDTO(UUID.randomUUID(), "Ama", null),
            createdAt = Instant.now(),
            lastActivityAt = Instant.now(),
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

    private fun buildGroupMemberDTO() =
        GroupMemberDTO(
            userId = UUID.randomUUID(),
            displayName = "Test created_by",
            avatarUrl = null,
            role = MemberRole.MEMBER,
            status = MemberStatus.ACTIVE,
            joinedAt = Instant.now(),
        )
}
