package com.devspace.fairshareapi.features.groups.service

import com.devspace.fairshareapi.core.exception.GroupNotFoundException
import com.devspace.fairshareapi.features.groups.domain.*
import com.devspace.fairshareapi.features.groups.dto.GroupInfo
import com.devspace.fairshareapi.features.groups.repository.GroupMemberRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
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

    @Test
    fun `getGroupInfoByUserId returns group info for active memberships`() {
        val userId = UUID.randomUUID()
        val group = buildGroup()
        val groupInfo = buildGroupInfo(group, memberCount = 3)
        whenever(
            groupMemberRepository.getGroupInfoByUserIdAndStatus(userId, GroupMemberStatus.ACTIVE)
        ).thenReturn(listOf(groupInfo))

        val result = service.getGroupInfoByUserId(userId)

        assertThat(result).hasSize(1)
        assertThat(result.first().getGroupEntity().id).isEqualTo(group.id)
        assertThat(result.first().getMemberCount()).isEqualTo(3)
    }

    @Test
    fun `getGroupInfoByUserId returns empty list when user has no active memberships`() {
        val userId = UUID.randomUUID()
        whenever(
            groupMemberRepository.getGroupInfoByUserIdAndStatus(userId, GroupMemberStatus.ACTIVE)
        ).thenReturn(emptyList())

        val result = service.getGroupInfoByUserId(userId)

        assertThat(result).isEmpty()
    }

    @Test
    fun `findGroupMembers returns members when authenticated user is an active member`() {
        val groupId = UUID.randomUUID()
        val userId = UUID.randomUUID()
        val group = buildGroup(groupId)
        val members = listOf(
            buildGroupMember(group, userId),
            buildGroupMember(group, UUID.randomUUID())
        )
        whenever(
            groupMemberRepository.findAllByGroup_IdAndStatus(groupId, GroupMemberStatus.ACTIVE)
        ).thenReturn(members)

        val result = service.findGroupMembers(groupId, userId)

        assertThat(result).hasSize(2)
    }

    @Test
    fun `findGroupMembers returns null when authenticated user is not in the group`() {
        val groupId = UUID.randomUUID()
        val userId = UUID.randomUUID()
        val group = buildGroup(groupId)
        val members = listOf(buildGroupMember(group, UUID.randomUUID()))
        whenever(
            groupMemberRepository.findAllByGroup_IdAndStatus(groupId, GroupMemberStatus.ACTIVE)
        ).thenReturn(members)

        val result = service.findGroupMembers(groupId, userId)

        assertThat(result).isNull()
    }

    @Test
    fun `findGroupMembers throws GroupNotFoundException when group has no active members`() {
        val groupId = UUID.randomUUID()
        val userId = UUID.randomUUID()
        whenever(
            groupMemberRepository.findAllByGroup_IdAndStatus(groupId, GroupMemberStatus.ACTIVE)
        ).thenReturn(emptyList())

        assertThrows<GroupNotFoundException> {
            service.findGroupMembers(groupId, userId)
        }
    }

    private fun buildGroupInfo(group: Group, memberCount: Long): GroupInfo {
        val info: GroupInfo = mock()
        whenever(info.getGroupEntity()).thenReturn(group)
        whenever(info.getMemberCount()).thenReturn(memberCount)
        return info
    }

    private fun buildGroup(id: UUID = UUID.randomUUID()) = Group(
        id = id,
        name = "Test Group",
        currency = "USD",
        inviteCode = "ABC123",
        inviteLinkToken = "hashed-token",
        createdBy = UUID.randomUUID(),
        status = GroupStatus.ACTIVE,
        createdAt = Instant.now(),
        updatedAt = Instant.now()
    )

    private fun buildGroupMember(group: Group, userId: UUID) = GroupMember(
        id = UUID.randomUUID(),
        group = group,
        userId = userId,
        role = GroupMemberRole.MEMBER,
        status = GroupMemberStatus.ACTIVE,
        joinedAt = Instant.now()
    )
}
