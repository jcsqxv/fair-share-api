package com.devspace.fairshareapi.shared.security

import com.devspace.fairshareapi.groups.domain.GroupInvite
import com.devspace.fairshareapi.groups.domain.InviteCodeDuration
import com.devspace.fairshareapi.groups.domain.MemberStatus
import com.devspace.fairshareapi.groups.repository.GroupInviteRepository
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.post
import java.time.Instant
import java.util.UUID

/** Only a live invite code lets someone join a group. */
class InviteCodeSecurityTest : ApiSecurityTestBase() {
    @Autowired
    lateinit var groupInviteRepository: GroupInviteRepository

    private fun newCode() =
        UUID
            .randomUUID()
            .toString()
            .replace("-", "")
            .take(22)

    private fun join(
        user: TestUser,
        code: String,
    ) = mockMvc.post("/api/v1/groups/join") {
        header("Authorization", user.bearer)
        contentType = MediaType.APPLICATION_JSON
        content = """{"code": "$code"}"""
    }

    private fun isMember(
        user: TestUser,
        groupId: UUID,
    ) = groupMemberRepository.existsByGroupIdAndUserIdAndStatus(groupId, user.id, MemberStatus.ACTIVE)

    private fun saveInvite(
        admin: TestUser,
        expiresAt: Instant,
        active: Boolean,
    ): GroupInvite {
        val group = createGroup(admin)
        return groupInviteRepository.save(
            GroupInvite(
                group = group,
                duration = InviteCodeDuration.ONE_DAY,
                code = newCode(),
                expiresAt = expiresAt,
                active = active,
                createdBy = admin.user,
            ),
        )
    }

    @Test
    fun `live invite code lets a user join`() {
        val invite = saveInvite(createUser("admin"), Instant.now().plusSeconds(3600), active = true)
        val joiner = createUser("joiner")

        join(joiner, invite.code).andExpect { status { isOk() } }

        assertTrue(isMember(joiner, invite.group.id))
    }

    @Test
    fun `expired invite code is rejected and the user is not added`() {
        val invite = saveInvite(createUser("admin"), Instant.now().minusSeconds(60), active = true)
        val joiner = createUser("joiner")

        join(joiner, invite.code).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("INVALID_INVITE") }
        }

        assertFalse(isMember(joiner, invite.group.id))
    }

    @Test
    fun `revoked invite code is rejected and the user is not added`() {
        val invite = saveInvite(createUser("admin"), Instant.now().plusSeconds(3600), active = false)
        val joiner = createUser("joiner")

        join(joiner, invite.code).andExpect {
            status { isNotFound() }
            jsonPath("$.error.code") { value("INVITE_NOT_FOUND") }
        }

        assertFalse(isMember(joiner, invite.group.id))
    }

    @Test
    fun `unknown invite code is rejected`() {
        join(createUser("joiner"), newCode()).andExpect {
            status { isNotFound() }
            jsonPath("$.error.code") { value("INVITE_NOT_FOUND") }
        }
    }
}
