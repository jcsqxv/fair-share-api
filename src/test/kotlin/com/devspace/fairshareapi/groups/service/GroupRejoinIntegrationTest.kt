package com.devspace.fairshareapi.groups.service

import com.devspace.fairshareapi.audit.domain.AuditAction
import com.devspace.fairshareapi.audit.repository.AuditLogRepository
import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.groups.domain.GroupInvite
import com.devspace.fairshareapi.groups.domain.GroupMember
import com.devspace.fairshareapi.groups.domain.InviteCodeDuration
import com.devspace.fairshareapi.groups.domain.MemberRole
import com.devspace.fairshareapi.groups.domain.MemberStatus
import com.devspace.fairshareapi.groups.repository.GroupInviteRepository
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.post
import java.time.Instant
import java.util.UUID

class GroupRejoinIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var groupInviteRepository: GroupInviteRepository

    @Autowired
    private lateinit var auditLogRepository: AuditLogRepository

    private lateinit var admin: TestUser
    private lateinit var member: TestUser
    private lateinit var group: Group
    private lateinit var invite: GroupInvite

    @BeforeEach
    fun setUp() {
        admin = createUser("admin")
        member = createUser("member")
        group = createGroup(admin, member)
        invite =
            groupInviteRepository.save(
                GroupInvite(
                    group = group,
                    duration = InviteCodeDuration.ONE_DAY,
                    code = UUID.randomUUID().toString().take(22),
                    expiresAt = Instant.now().plusSeconds(3600),
                    active = true,
                    createdBy = admin.user,
                ),
            )
    }

    @Test
    fun `a member who left can rejoin with a live invite`() {
        val original = membershipOf(member)
        leave(member)

        assertEquals(200, join(member))

        val rejoined = membershipOf(member)
        assertEquals(original.id, rejoined.id)
        assertEquals(MemberStatus.ACTIVE, rejoined.status)
        assertEquals(MemberRole.MEMBER, rejoined.role)
        assertNull(rejoined.leftAt)
        assertTrue(rejoined.joinedAt.isAfter(original.joinedAt))
        assertEquals(1, groupInviteRepository.findById(invite.id).orElseThrow().useCount)
        assertEquals(1, joinedAuditCount())
    }

    @Test
    fun `a removed member's live invite only asks an admin to let them back`() {
        mockMvc
            .delete("/api/v1/groups/${group.id}/members/${member.id}") {
                header("Authorization", admin.bearer)
            }.andExpect { status { isNoContent() } }

        // A join request (FS-053), not a membership
        assertEquals(202, join(member))

        assertEquals(MemberStatus.REMOVED, membershipOf(member).status)
        assertEquals(1, groupInviteRepository.findById(invite.id).orElseThrow().useCount)
        assertEquals(0, joinedAuditCount())
    }

    @Test
    fun `a former admin rejoins as an ordinary member`() {
        val formerAdmin = membershipOf(member)
        formerAdmin.role = MemberRole.ADMIN
        groupMemberRepository.save(formerAdmin)
        leave(member)

        assertEquals(200, join(member))

        assertEquals(MemberRole.MEMBER, membershipOf(member).role)
    }

    @Test
    fun `an active member still cannot join twice`() {
        assertEquals(409, join(member))
    }

    private fun leave(user: TestUser) {
        mockMvc
            .post("/api/v1/groups/${group.id}/leave") {
                header("Authorization", user.bearer)
            }.andExpect { status { isNoContent() } }
    }

    private fun join(user: TestUser): Int =
        mockMvc
            .post("/api/v1/groups/join") {
                header("Authorization", user.bearer)
                contentType = MediaType.APPLICATION_JSON
                content = """{"code":"${invite.code}"}"""
            }.andReturn()
            .response
            .status

    private fun membershipOf(user: TestUser): GroupMember =
        groupMemberRepository.findAllWithUserByGroupIdSorted(group.id).single { it.user.id == user.id }

    private fun joinedAuditCount(): Int =
        auditLogRepository.findAll().count { it.groupId == group.id && it.action == AuditAction.MEMBER_JOINED }
}
