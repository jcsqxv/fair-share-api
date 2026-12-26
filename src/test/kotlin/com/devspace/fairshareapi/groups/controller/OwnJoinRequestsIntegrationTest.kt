package com.devspace.fairshareapi.groups.controller

import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.groups.domain.GroupInvite
import com.devspace.fairshareapi.groups.domain.InviteCodeDuration
import com.devspace.fairshareapi.groups.repository.GroupInviteRepository
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import com.jayway.jsonpath.JsonPath
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import java.time.Instant
import java.util.UUID

/** A person seeing the requests to join they have made, and withdrawing one still waiting. */
class OwnJoinRequestsIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var groupInviteRepository: GroupInviteRepository

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    // Ama runs both groups; Yaw and Esi want to join
    private lateinit var ama: TestUser
    private lateinit var yaw: TestUser
    private lateinit var esi: TestUser
    private lateinit var flat: Group
    private lateinit var trip: Group

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        yaw = createUser("Yaw")
        esi = createUser("Esi")
        flat = approvalGroup("Flat")
        trip = approvalGroup("Trip")
    }

    @Test
    fun `a person lists only their own requests, newest first, decided ones included`() {
        val flatRequest = join(yaw, flat).idOf()
        val tripRequest = join(yaw, trip).idOf()
        join(esi, flat)
        mockMvc.post("/api/v1/groups/${flat.id}/join-requests/$flatRequest/reject") { header("Authorization", ama.bearer) }

        mine(yaw).andExpect {
            status { isOk() }
            jsonPath("$.length()") { value(2) }
            jsonPath("$[0].id") { value(tripRequest) }
            jsonPath("$[0].groupName") { value("Trip") }
            jsonPath("$[0].status") { value("PENDING") }
            jsonPath("$[1].id") { value(flatRequest) }
            jsonPath("$[1].status") { value("REJECTED") }
        }
        mine(ama).andExpect { jsonPath("$.length()") { value(0) } }
    }

    @Test
    fun `withdrawing a pending request takes it off the admins' list and lets the person ask again`() {
        val requestId = join(yaw, flat).idOf()

        cancel(yaw, requestId).andExpect {
            status { isOk() }
            jsonPath("$.id") { value(requestId) }
            jsonPath("$.status") { value("CANCELLED") }
            jsonPath("$.decidedAt") { exists() }
        }

        mockMvc
            .get("/api/v1/groups/${flat.id}/join-requests") { header("Authorization", ama.bearer) }
            .andExpect { jsonPath("$.length()") { value(0) } }
        mockMvc
            .post("/api/v1/groups/${flat.id}/join-requests/$requestId/approve") { header("Authorization", ama.bearer) }
            .andExpect { status { isBadRequest() } }
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT resource_type FROM audit_logs WHERE group_id = ? AND action = 'JOIN_REQUEST_CANCELLED' AND resource_id = ?",
                String::class.java,
                flat.id,
                UUID.fromString(requestId),
            ),
        ).isEqualTo("JOIN_REQUEST")

        join(yaw, flat).andExpect {
            status { isAccepted() }
            jsonPath("$.status") { value("PENDING") }
        }
    }

    @Test
    fun `only the person who asked can withdraw, and only while it is pending`() {
        val requestId = join(yaw, flat).idOf()

        cancel(esi, requestId).andExpect {
            status { isNotFound() }
            jsonPath("$.error.code") { value("JOIN_REQUEST_NOT_FOUND") }
        }
        cancel(ama, requestId).andExpect { status { isNotFound() } }
        cancel(yaw, UUID.randomUUID().toString()).andExpect { status { isNotFound() } }

        mockMvc.post("/api/v1/groups/${flat.id}/join-requests/$requestId/approve") { header("Authorization", ama.bearer) }
        cancel(yaw, requestId).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("INVALID_STATE_TRANSITION") }
        }
    }

    private fun approvalGroup(name: String): Group {
        val group = createGroup(ama)
        jdbcTemplate.update("UPDATE groups SET name = ?, join_approval_required = true WHERE id = ?", name, group.id)
        groupInviteRepository.save(
            GroupInvite(
                group = group,
                duration = InviteCodeDuration.ONE_DAY,
                code = UUID.randomUUID().toString().take(22),
                expiresAt = Instant.now().plusSeconds(3600),
                active = true,
                createdBy = ama.user,
            ),
        )
        return group
    }

    private fun join(
        user: TestUser,
        group: Group,
    ): ResultActionsDsl {
        val code = groupInviteRepository.findAllByGroupIdAndActiveTrueAndExpiresAtAfter(group.id, Instant.now()).single().code
        return mockMvc.post("/api/v1/groups/join") {
            header("Authorization", user.bearer)
            contentType = MediaType.APPLICATION_JSON
            content = """{"code":"$code"}"""
        }
    }

    private fun mine(user: TestUser): ResultActionsDsl =
        mockMvc.get("/api/v1/account/join-requests") { header("Authorization", user.bearer) }

    private fun cancel(
        user: TestUser,
        requestId: String,
    ): ResultActionsDsl = mockMvc.post("/api/v1/account/join-requests/$requestId/cancel") { header("Authorization", user.bearer) }

    private fun ResultActionsDsl.idOf(): String = JsonPath.read(andReturn().response.contentAsString, "$.id")
}
