package com.devspace.fairshareapi.features.groups.service

import com.devspace.fairshareapi.features.groups.domain.*
import com.devspace.fairshareapi.features.groups.repository.GroupMemberRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import java.time.Instant
import java.util.*

class GroupMemberServiceTest {

    private val groupMemberRepository: GroupMemberRepository = mock()
    private lateinit var service: GroupMemberService

    @BeforeEach
    fun setup() {
        service = GroupMemberService(groupMemberRepository)
    }

    @Test
    fun `createGroupMember saves and returns GroupMember with ACTIVE status`() {
        val group = buildGroup()
        val userId = UUID.randomUUID()
        whenever(groupMemberRepository.save(any<GroupMember>())).thenAnswer { it.arguments[0] as GroupMember }

        val result = service.createGroupMember(group, userId, GroupMemberRole.ADMIN)

        assertThat(result.userId).isEqualTo(userId)
        assertThat(result.role).isEqualTo(GroupMemberRole.ADMIN)
        assertThat(result.status).isEqualTo(GroupMemberStatus.ACTIVE)
        assertThat(result.joinedAt).isNotNull()
    }

    @Test
    fun `createGroupMember sets joinedAt to current time`() {
        val group = buildGroup()
        val before = Instant.now()
        whenever(groupMemberRepository.save(any<GroupMember>())).thenAnswer { it.arguments[0] as GroupMember }

        val result = service.createGroupMember(group, UUID.randomUUID(), GroupMemberRole.MEMBER)

        assertThat(result.joinedAt).isAfterOrEqualTo(before)
    }

    private fun buildGroup() = Group(
        id = UUID.randomUUID(),
        name = "Test Group",
        currency = "USD",
        inviteCode = "ABC123",
        inviteLinkToken = "hashed-token",
        createdBy = UUID.randomUUID(),
        status = GroupStatus.ACTIVE,
        createdAt = Instant.now(),
        updatedAt = Instant.now()
    )
}
