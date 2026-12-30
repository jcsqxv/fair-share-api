package com.devspace.fairshareapi.groups.controller

import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.groups.domain.GroupInvite
import com.devspace.fairshareapi.groups.domain.GroupStatus
import com.devspace.fairshareapi.groups.domain.InviteCodeDuration
import com.devspace.fairshareapi.groups.domain.MemberStatus
import com.devspace.fairshareapi.groups.repository.GroupInviteRepository
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.hasEntry
import org.hamcrest.Matchers.nullValue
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

/** Looking at an invite link before deciding to join. */
class InvitePreviewIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var groupInviteRepository: GroupInviteRepository

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    // Ama is the admin and Kofi a member; Yaw has the link
    private lateinit var ama: TestUser
    private lateinit var kofi: TestUser
    private lateinit var yaw: TestUser
    private lateinit var group: Group

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        kofi = createUser("Kofi")
        yaw = createUser("Yaw")
        group = createGroup(ama, kofi)
    }

    @Test
    fun `a live link names the group and counts its active members`() {
        val left = createUser("Esi")
        addFormerMember(left, MemberStatus.LEFT)

        look(yaw, saveInvite().code).andExpect {
            status { isOk() }
            jsonPath("$.groupName") { value(group.name) }
            jsonPath("$.memberCount") { value(2) }
            jsonPath("$.approvalRequired") { value(false) }
            jsonPath("$.groupFull") { value(false) }
            jsonPath("$", hasEntry(equalTo("groupId"), nullValue()))
            jsonPath("$.memberLimit") { value(30) }
            jsonPath("$.length()") { value(6) }
        }
    }

    @Test
    fun `approval is needed when the group asks for it`() {
        jdbcTemplate.update("UPDATE groups SET join_approval_required = true WHERE id = ?", group.id)

        look(yaw, saveInvite().code).andExpect { jsonPath("$.approvalRequired") { value(true) } }
    }

    @Test
    fun `with approval off, someone removed still needs it, and someone who left doesn't`() {
        val code = saveInvite().code
        val removed = createUser("Esi")
        addFormerMember(removed, MemberStatus.REMOVED)
        addFormerMember(yaw, MemberStatus.LEFT)

        look(removed, code).andExpect {
            status { isOk() }
            jsonPath("$.approvalRequired") { value(true) }
            jsonPath("$", hasEntry(equalTo("groupId"), nullValue()))
        }
        look(yaw, code).andExpect {
            status { isOk() }
            jsonPath("$.approvalRequired") { value(false) }
            jsonPath("$", hasEntry(equalTo("groupId"), nullValue()))
        }
    }

    @Test
    fun `a member gets the group's id, to go straight to it`() {
        look(kofi, saveInvite().code).andExpect {
            status { isOk() }
            jsonPath("$.groupId") { value(group.id.toString()) }
            jsonPath("$.groupName") { value(group.name) }
        }
    }

    @Test
    fun `a link that can't be used gives the same error as joining, without the code`() {
        val expired = saveInvite(expiresAt = Instant.now().minusSeconds(60)).code
        val switchedOff = saveInvite(active = false).code
        val archived = saveInvite(duration = InviteCodeDuration.SEVEN_DAYS, group = archivedGroup()).code

        mapOf(
            newCode() to (404 to "INVITE_NOT_FOUND"),
            switchedOff to (404 to "INVITE_NOT_FOUND"),
            expired to (400 to "INVALID_INVITE"),
            archived to (400 to "ARCHIVED_GROUP"),
        ).forEach { (code, expected) ->
            val looked =
                look(yaw, code)
                    .andExpect {
                        status { isEqualTo(expected.first) }
                        jsonPath("$.error.code") { value(expected.second) }
                    }.body()
            val joined = join(yaw, code).andExpect { status { isEqualTo(expected.first) } }.body()

            assertThat(looked).isEqualTo(joined).doesNotContain(code)
        }
    }

    @Test
    fun `looking changes nothing`() {
        val invite = saveInvite()
        val auditEntries = auditEntries()

        repeat(3) { look(yaw, invite.code).andExpect { status { isOk() } } }

        assertThat(groupInviteRepository.findById(invite.id).get().useCount).isZero()
        assertThat(auditEntries()).isEqualTo(auditEntries)
        assertThat(groupMemberRepository.findByGroupIdAndUserId(group.id, yaw.id)).isNull()

        join(yaw, invite.code).andExpect { status { isOk() } }
        assertThat(groupInviteRepository.findById(invite.id).get().useCount).isEqualTo(1)
    }

    @Test
    fun `looking needs a login`() {
        mockMvc.get("/api/v1/invites/${saveInvite().code}").andExpect { status { isUnauthorized() } }
    }

    private fun look(
        user: TestUser,
        code: String,
    ): ResultActionsDsl = mockMvc.get("/api/v1/invites/$code") { header("Authorization", user.bearer) }

    private fun join(
        user: TestUser,
        code: String,
    ): ResultActionsDsl =
        mockMvc.post("/api/v1/groups/join") {
            header("Authorization", user.bearer)
            contentType = MediaType.APPLICATION_JSON
            content = """{"code": "$code"}"""
        }

    private fun ResultActionsDsl.body(): String = andReturn().response.contentAsString

    private fun newCode() = UUID.randomUUID().toString().take(22)

    private fun saveInvite(
        expiresAt: Instant = Instant.now().plusSeconds(3600),
        active: Boolean = true,
        duration: InviteCodeDuration = InviteCodeDuration.ONE_DAY,
        group: Group = this.group,
    ): GroupInvite =
        groupInviteRepository.save(
            GroupInvite(
                group = group,
                duration = duration,
                code = newCode(),
                expiresAt = expiresAt,
                active = active,
                createdBy = ama.user,
            ),
        )

    private fun archivedGroup(): Group = groupRepository.save(createGroup(ama).apply { status = GroupStatus.ARCHIVED })

    private fun addFormerMember(
        user: TestUser,
        status: MemberStatus,
    ) {
        jdbcTemplate.update(
            "INSERT INTO group_members (id, group_id, user_id, role, status, left_at) VALUES (?, ?, ?, 'MEMBER', ?, now())",
            UUID.randomUUID(),
            group.id,
            user.id,
            status.name,
        )
    }

    private fun auditEntries(): Int =
        jdbcTemplate.queryForObject("SELECT COUNT(*) FROM audit_logs WHERE group_id = ?", Int::class.java, group.id)!!
}
