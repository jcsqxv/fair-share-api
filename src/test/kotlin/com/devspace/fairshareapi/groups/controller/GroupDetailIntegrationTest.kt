package com.devspace.fairshareapi.groups.controller

import com.devspace.fairshareapi.currencies.service.ExchangeRateService
import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.groups.domain.GroupInvite
import com.devspace.fairshareapi.groups.domain.InviteCodeDuration
import com.devspace.fairshareapi.groups.repository.GroupInviteRepository
import com.devspace.fairshareapi.shared.countQueries
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import com.jayway.jsonpath.JsonPath
import jakarta.persistence.EntityManagerFactory
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.patch
import org.springframework.test.web.servlet.post
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

/** A group's answer has everyone in it, as the member list does, and the limits people can run into. */
class GroupDetailIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var groupInviteRepository: GroupInviteRepository

    @Autowired
    private lateinit var entityManagerFactory: EntityManagerFactory

    // Creating a group asks whether its currency is supported
    @MockitoBean
    private lateinit var exchangeRateService: ExchangeRateService

    // Ama is the admin. Kofi shows a phone number, Yaw has one but doesn't show it, and Esi left
    private lateinit var ama: TestUser
    private lateinit var kofi: TestUser
    private lateinit var yaw: TestUser
    private lateinit var esi: TestUser
    private lateinit var group: Group

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        kofi = createUser("Kofi")
        yaw = createUser("Yaw")
        esi = createUser("Esi")
        group = createGroup(ama, esi, kofi, yaw)
        listOf(kofi, yaw, esi).forEach {
            jdbcTemplate.update("UPDATE users SET phone_number = ? WHERE id = ?", NUMBER, it.id)
        }
        listOf(kofi, esi).forEach {
            jdbcTemplate.update("UPDATE group_members SET phone_number_shown = true WHERE user_id = ?", it.id)
        }
        jdbcTemplate.update(
            "UPDATE group_members SET status = 'LEFT', left_at = GREATEST(now(), joined_at), phone_number_shown = false " +
                "WHERE user_id = ?",
            esi.id,
        )
    }

    @Test
    fun `members are what the member list answers, to an admin and to a member`() {
        listOf(ama, kofi, yaw).forEach { caller ->
            val members = read(detail(caller), "$.members")

            assertThat(members).isEqualTo(read(memberList(caller, group.id), "$"))
            assertThat(members).hasSize(4)
        }
        val seenByAma = read(detail(ama), "$.members")
        assertThat(seenByAma.map { it["phoneNumber"] }).containsExactly(null, NUMBER, null, null)
        assertThat(seenByAma.last()["status"]).isEqualTo("LEFT")
        assertThat(read(detail(ama), "$.activeMembers").map { it["phoneNumber"] }).containsOnlyNulls()
    }

    @Test
    fun `changing, creating and joining a group answer with everyone too`() {
        val changed =
            mockMvc.patch("/api/v1/groups/${group.id}") {
                header("Authorization", ama.bearer)
                contentType = MediaType.APPLICATION_JSON
                content = """{"name": "Home"}"""
            }
        assertThat(read(changed, "$.members")).isEqualTo(read(memberList(ama, group.id), "$"))

        val created =
            mockMvc.post("/api/v1/groups") {
                header("Authorization", ama.bearer)
                contentType = MediaType.APPLICATION_JSON
                content = """{"name": "Trip", "currency": "USD"}"""
            }
        val createdId = UUID.fromString(JsonPath.read<String>(body(created), "$.id"))
        assertThat(read(created, "$.members").map { it["userId"] }).containsExactly(ama.id.toString())
        assertThat(JsonPath.read<Int>(body(created), "$.memberLimit")).isEqualTo(30)

        val code = "trip-code"
        groupInviteRepository.save(
            GroupInvite(
                group = groupRepository.findById(createdId).orElseThrow(),
                duration = InviteCodeDuration.ONE_DAY,
                code = code,
                expiresAt = Instant.now().plus(1, ChronoUnit.DAYS),
                active = true,
                createdBy = ama.user,
            ),
        )
        mockMvc.get("/api/v1/invites/$code") { header("Authorization", kofi.bearer) }.andExpect { jsonPath("$.memberLimit") { value(30) } }
        val joined =
            mockMvc.post("/api/v1/groups/join") {
                header("Authorization", kofi.bearer)
                contentType = MediaType.APPLICATION_JSON
                content = """{"code": "$code"}"""
            }
        assertThat(read(joined, "$.members").map { it["userId"] }).containsExactly(ama.id.toString(), kofi.id.toString())
        assertThat(read(joined, "$.members").map { it["phoneNumberShown"] }).containsExactly(null, false)
    }

    @Test
    fun `the limits are in the account and the group`() {
        mockMvc.get("/api/v1/account") { header("Authorization", ama.bearer) }.andExpect { jsonPath("$.groupLimit") { value(50) } }
        detail(ama).andExpect { jsonPath("$.memberLimit") { value(30) } }
    }

    @Test
    fun `reading a group takes one query more than listing its members`() {
        fun queries(request: () -> ResultActionsDsl) = entityManagerFactory.countQueries { request().andExpect { status { isOk() } } }
        // Someone's first request ever also links their account
        detail(ama)
        val list = queries { memberList(ama, group.id) }

        // The list takes one besides signing in, so the group takes two: everyone in it, and the group itself
        assertThat(queries { detail(ama) }).isEqualTo(list + 1)
    }

    private fun detail(caller: TestUser) = mockMvc.get("/api/v1/groups/${group.id}") { header("Authorization", caller.bearer) }

    private fun memberList(
        caller: TestUser,
        groupId: UUID,
    ) = mockMvc.get("/api/v1/groups/$groupId/members") { header("Authorization", caller.bearer) }

    private fun body(response: ResultActionsDsl) =
        response
            .andReturn()
            .response.contentAsString

    private fun read(
        response: ResultActionsDsl,
        path: String,
    ): List<Map<String, Any?>> = JsonPath.read(body(response), path)

    private companion object {
        const val NUMBER = "+233241234567"
    }
}
