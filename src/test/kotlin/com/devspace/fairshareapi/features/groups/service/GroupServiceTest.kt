package com.devspace.fairshareapi.features.groups.service

import com.devspace.fairshareapi.core.audit.domain.AuditAction
import com.devspace.fairshareapi.core.audit.domain.AuditResourceType
import com.devspace.fairshareapi.core.audit.service.AuditLogService
import com.devspace.fairshareapi.core.currency.service.ExchangeRateService
import com.devspace.fairshareapi.core.exception.AccessDeniedException
import com.devspace.fairshareapi.core.exception.ArchivedGroupException
import com.devspace.fairshareapi.core.exception.BusinessRuleException
import com.devspace.fairshareapi.core.exception.GroupNotFoundException
import com.devspace.fairshareapi.features.account.domain.User
import com.devspace.fairshareapi.features.account.service.UserService
import com.devspace.fairshareapi.features.groups.domain.*
import com.devspace.fairshareapi.features.groups.dto.CreateGroupRequest
import com.devspace.fairshareapi.features.groups.dto.GroupInfo
import com.devspace.fairshareapi.features.groups.dto.UpdateGroupRequest
import com.devspace.fairshareapi.features.groups.repository.GroupRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.*
import java.time.Instant
import java.util.*

class GroupServiceTest {

    private val groupRepository: GroupRepository = mock()
    private val userService: UserService = mock()
    private val exchangeRateService: ExchangeRateService = mock()
    private val groupMemberService: GroupMemberService = mock()
    private val auditLogService: AuditLogService = mock()
    private lateinit var service: GroupService

    private val owner = buildUser()

    @BeforeEach
    fun setup() {
        service = GroupService(groupRepository, userService, exchangeRateService, groupMemberService, auditLogService)
        whenever(userService.getAuthenticatedUser()).thenReturn(owner)
        whenever(userService.getAuthenticatedUserId()).thenReturn(owner.id!!)
        whenever(groupRepository.existsByInviteCode(any())).thenReturn(false)
        whenever(auditLogService.toAuditJson(any())).thenReturn("{}")
    }

    @Test
    fun `createGroup saves group and returns GroupDetailDTO`() {
        val group = buildGroup()
        val groupMember = buildGroupMember(group)
        doNothing().`when`(exchangeRateService).validateCurrencyCode("USD")
        whenever(groupRepository.save(any<Group>())).thenReturn(group)
        whenever(groupMemberService.createGroupMember(any(), any(), any())).thenReturn(groupMember)

        val result = service.createGroup(buildRequest())

        assertThat(result.id).isEqualTo(group.id)
        assertThat(result.name).isEqualTo(group.name)
        assertThat(result.currency).isEqualTo(group.currency)
        assertThat(result.members).hasSize(1)
        assertThat(result.inviteCode).isNotNull()
        verify(groupRepository).save(any())
        verify(groupMemberService).createGroupMember(any(), any(), any())
        verify(auditLogService).log(
            group.createdBy,
            group.id,
            AuditAction.GROUP_CREATED,
            AuditResourceType.GROUP,
            group.id!!,
            null,
            group
        )
    }

    @Test
    fun `createGroup throws BusinessRuleException for unsupported currency`() {
        whenever(exchangeRateService.validateCurrencyCode("XYZ"))
            .thenThrow(BusinessRuleException("Currency not supported"))

        assertThrows<BusinessRuleException> {
            service.createGroup(buildRequest(currency = "XYZ"))
        }
    }

    @Test
    fun `createGroup throws IllegalStateException when invite code generation fails after 5 retries`() {
        whenever(groupRepository.existsByInviteCode(any())).thenReturn(true)

        assertThrows<IllegalStateException> {
            service.createGroup(buildRequest())
        }
    }

    @Test
    fun `createGroup sets caller as ADMIN member`() {
        val group = buildGroup()
        val groupMember = buildGroupMember(group, role = GroupMemberRole.ADMIN)
        doNothing().`when`(exchangeRateService).validateCurrencyCode("USD")
        whenever(groupRepository.save(any<Group>())).thenReturn(group)
        whenever(groupMemberService.createGroupMember(any(), any(), any())).thenReturn(groupMember)

        val result = service.createGroup(buildRequest())

        assertThat(result.members.first().role).isEqualTo(GroupMemberRole.ADMIN)
    }

    @Test
    fun `createGroup includes inviteCode in response`() {
        val group = buildGroup()
        val groupMember = buildGroupMember(group)
        doNothing().`when`(exchangeRateService).validateCurrencyCode("USD")
        whenever(groupRepository.save(any<Group>())).thenReturn(group)
        whenever(groupMemberService.createGroupMember(any(), any(), any())).thenReturn(groupMember)

        val result = service.createGroup(buildRequest())

        assertThat(result.inviteCode).isNotNull()
        assertThat(result.inviteCode).hasSize(6)
    }

    @Test
    fun `getGroups returns list of GroupSummaryDTO for authenticated user`() {
        val group = buildGroup()
        val groupInfo = buildGroupInfo(group, memberCount = 2)
        whenever(groupMemberService.getGroupInfoByUserId(owner.id!!)).thenReturn(listOf(groupInfo))

        val result = service.getGroups()

        assertThat(result).hasSize(1)
        assertThat(result.first().id).isEqualTo(group.id)
        assertThat(result.first().memberCount).isEqualTo(2)
    }

    @Test
    fun `getGroups returns empty list when user has no active group memberships`() {
        whenever(groupMemberService.getGroupInfoByUserId(owner.id!!)).thenReturn(emptyList())

        val result = service.getGroups()

        assertThat(result).isEmpty()
    }

    @Test
    fun `getGroups stubs yourBalance as zero`() {
        val group = buildGroup()
        val groupInfo = buildGroupInfo(group, memberCount = 1)
        whenever(groupMemberService.getGroupInfoByUserId(owner.id!!)).thenReturn(listOf(groupInfo))

        val result = service.getGroups()

        assertThat(result.first().yourBalance).isEqualByComparingTo("0")
    }

    @Test
    fun `getGroup returns GroupDetailDTO for active member`() {
        val group = buildGroup()
        val member = buildGroupMember(group, GroupMemberRole.ADMIN, owner.id!!)
        val userIdMap = mapOf(Pair(owner.id!!, owner))
        whenever(groupMemberService.findGroupMembers(group.id!!, owner.id!!)).thenReturn(listOf(member))
        whenever(userService.findAllByIds(setOf(owner.id!!))).thenReturn(userIdMap)

        val result = service.getGroup(group.id!!)

        assertThat(result.id).isEqualTo(group.id)
        assertThat(result.members).hasSize(1)
    }

    @Test
    fun `getGroup returns inviteCode for ADMIN caller`() {
        val group = buildGroup()
        val member = buildGroupMember(group, GroupMemberRole.ADMIN, owner.id!!)
        val userIdMap = mapOf(Pair(owner.id!!, owner))
        whenever(groupMemberService.findGroupMembers(group.id!!, owner.id!!)).thenReturn(listOf(member))
        whenever(userService.findAllByIds(setOf(owner.id!!))).thenReturn(userIdMap)

        val result = service.getGroup(group.id!!)

        assertThat(result.inviteCode).isEqualTo(group.inviteCode)
    }

    @Test
    fun `getGroup returns null inviteCode for MEMBER caller`() {
        val group = buildGroup()
        val member = buildGroupMember(group, GroupMemberRole.MEMBER, owner.id!!)
        val userIdMap = mapOf(Pair(owner.id!!, owner))
        whenever(groupMemberService.findGroupMembers(group.id!!, owner.id!!)).thenReturn(listOf(member))
        whenever(userService.findAllByIds(setOf(owner.id!!))).thenReturn(userIdMap)

        val result = service.getGroup(group.id!!)

        assertThat(result.inviteCode).isNull()
    }

    @Test
    fun `getGroup throws GroupNotFoundException for non-member`() {
        val groupId = UUID.randomUUID()
        whenever(groupMemberService.findGroupMembers(groupId, owner.id!!))
            .thenThrow(GroupNotFoundException())

        assertThrows<GroupNotFoundException> {
            service.getGroup(groupId)
        }
    }

    @Test
    fun `updateGroupInfo returns current group when no updates provided`() {
        val group = buildGroup()
        val member = buildGroupMember(group, GroupMemberRole.ADMIN, owner.id!!)
        whenever(groupMemberService.findGroupMembers(group.id!!, owner.id!!)).thenReturn(listOf(member))
        whenever(userService.findAllByIds(any())).thenReturn(mapOf(owner.id!! to owner))

        val result = service.updateGroupInfo(group.id!!, UpdateGroupRequest(null, null, null))

        assertThat(result.id).isEqualTo(group.id)
        verify(groupRepository, never()).save(any())
    }

    @Test
    fun `updateGroupInfo updates name and saves group`() {
        val group = buildGroup()
        val member = buildGroupMember(group, GroupMemberRole.ADMIN, owner.id!!)
        whenever(groupMemberService.findGroupMemberRole(group.id!!, owner.id!!)).thenReturn(GroupMemberRole.ADMIN)
        whenever(groupMemberService.findGroupMembers(group.id!!, owner.id!!)).thenReturn(listOf(member))
        whenever(userService.findAllByIds(any())).thenReturn(mapOf(owner.id!! to owner))
        whenever(groupRepository.save(any<Group>())).thenAnswer { it.arguments[0] as Group }

        val result = service.updateGroupInfo(group.id!!, UpdateGroupRequest(name = "New Name", null, null))

        assertThat(result.name).isEqualTo("New Name")
        verify(groupRepository).save(any())
        verify(auditLogService).log(
            eq(owner.id!!),
            eq(group.id!!),
            eq(AuditAction.GROUP_UPDATED),
            eq(AuditResourceType.GROUP),
            eq(group.id!!),
            any<String>(),
            any()
        )
    }

    @Test
    fun `updateGroupInfo throws AccessDeniedException for MEMBER caller`() {
        val group = buildGroup()
        whenever(groupMemberService.findGroupMemberRole(group.id!!, owner.id!!)).thenReturn(GroupMemberRole.MEMBER)

        assertThrows<AccessDeniedException> {
            service.updateGroupInfo(group.id!!, UpdateGroupRequest(name = "New Name", null, null))
        }

        verify(groupRepository, never()).save(any())
    }

    @Test
    fun `updateGroupInfo throws BusinessRuleException for archived group`() {
        val group = buildGroup(status = GroupStatus.ARCHIVED)
        val member = buildGroupMember(group, GroupMemberRole.ADMIN, owner.id!!)
        whenever(groupMemberService.findGroupMemberRole(group.id!!, owner.id!!)).thenReturn(GroupMemberRole.ADMIN)
        whenever(groupMemberService.findGroupMembers(group.id!!, owner.id!!)).thenReturn(listOf(member))
        whenever(userService.findAllByIds(any())).thenReturn(mapOf(owner.id!! to owner))

        assertThrows<ArchivedGroupException> {
            service.updateGroupInfo(group.id!!, UpdateGroupRequest(name = "New Name", null, null))
        }

        verify(groupRepository, never()).save(any())
    }

    @Test
    fun `updateGroupInfo throws GroupNotFoundException for non-member`() {
        val groupId = UUID.randomUUID()
        whenever(groupMemberService.findGroupMemberRole(groupId, owner.id!!)).thenReturn(GroupMemberRole.ADMIN)
        whenever(groupMemberService.findGroupMembers(groupId, owner.id!!)).thenReturn(null)

        assertThrows<GroupNotFoundException> {
            service.updateGroupInfo(groupId, UpdateGroupRequest(name = "New Name", null, null))
        }
    }

    @Test
    fun `archiveGroup sets status to ARCHIVED`() {
        val group = buildGroup(status = GroupStatus.ACTIVE)
        val member = buildGroupMember(group, GroupMemberRole.ADMIN, owner.id!!)
        whenever(groupMemberService.findGroupMemberRole(group.id!!, owner.id!!)).thenReturn(GroupMemberRole.ADMIN)
        whenever(groupMemberService.findGroupMembers(group.id!!, owner.id!!)).thenReturn(listOf(member))
        whenever(userService.findAllByIds(any())).thenReturn(mapOf(owner.id!! to owner))
        whenever(groupRepository.save(any<Group>())).thenAnswer { it.arguments[0] as Group }

        val result = service.archiveGroup(group.id!!)

        assertThat(result.status).isEqualTo(GroupStatus.ARCHIVED)
        verify(groupRepository).save(any())
    }

    @Test
    fun `archiveGroup throws AccessDeniedException for MEMBER caller`() {
        val groupId = UUID.randomUUID()
        whenever(groupMemberService.findGroupMemberRole(groupId, owner.id!!)).thenReturn(GroupMemberRole.MEMBER)

        assertThrows<AccessDeniedException> {
            service.archiveGroup(groupId)
        }
    }

    @Test
    fun `archiveGroup throws BusinessRuleException when group already archived`() {
        val group = buildGroup(status = GroupStatus.ARCHIVED)
        val member = buildGroupMember(group, GroupMemberRole.ADMIN, owner.id!!)
        whenever(groupMemberService.findGroupMemberRole(group.id!!, owner.id!!)).thenReturn(GroupMemberRole.ADMIN)
        whenever(groupMemberService.findGroupMembers(group.id!!, owner.id!!)).thenReturn(listOf(member))
        whenever(userService.findAllByIds(any())).thenReturn(mapOf(owner.id!! to owner))

        assertThrows<ArchivedGroupException> {
            service.archiveGroup(group.id!!)
        }
    }

    @Test
    fun `reactivateGroup sets status to ACTIVE`() {
        val group = buildGroup(status = GroupStatus.ARCHIVED)
        val member = buildGroupMember(group, GroupMemberRole.ADMIN, owner.id!!)
        whenever(groupMemberService.findGroupMemberRole(group.id!!, owner.id!!)).thenReturn(GroupMemberRole.ADMIN)
        whenever(groupMemberService.findGroupMembers(group.id!!, owner.id!!)).thenReturn(listOf(member))
        whenever(userService.findAllByIds(any())).thenReturn(mapOf(owner.id!! to owner))
        whenever(groupRepository.save(any<Group>())).thenAnswer { it.arguments[0] as Group }

        val result = service.reactivateGroup(group.id!!)

        assertThat(result.status).isEqualTo(GroupStatus.ACTIVE)
        verify(groupRepository).save(any())
    }

    @Test
    fun `reactivateGroup throws AccessDeniedException for MEMBER caller`() {
        val groupId = UUID.randomUUID()
        whenever(groupMemberService.findGroupMemberRole(groupId, owner.id!!)).thenReturn(GroupMemberRole.MEMBER)

        assertThrows<AccessDeniedException> {
            service.reactivateGroup(groupId)
        }
    }

    @Test
    fun `reactivateGroup throws BusinessRuleException when group already active`() {
        val group = buildGroup(status = GroupStatus.ACTIVE)
        val member = buildGroupMember(group, GroupMemberRole.ADMIN, owner.id!!)
        whenever(groupMemberService.findGroupMemberRole(group.id!!, owner.id!!)).thenReturn(GroupMemberRole.ADMIN)
        whenever(groupMemberService.findGroupMembers(group.id!!, owner.id!!)).thenReturn(listOf(member))
        whenever(userService.findAllByIds(any())).thenReturn(mapOf(owner.id!! to owner))

        assertThrows<BusinessRuleException> {
            service.reactivateGroup(group.id!!)
        }
    }

    private fun buildRequest(currency: String = "USD") = CreateGroupRequest(
        name = "Test Group",
        description = null,
        currency = currency,
        endDate = null
    )

    private fun buildGroupInfo(group: Group, memberCount: Long): GroupInfo {
        val info: GroupInfo = mock()
        whenever(info.getGroupEntity()).thenReturn(group)
        whenever(info.getMemberCount()).thenReturn(memberCount)
        return info
    }

    private fun buildGroup(id: UUID = UUID.randomUUID(), status: GroupStatus = GroupStatus.ACTIVE) = Group(
        id = id,
        name = "Test Group",
        currency = "USD",
        inviteCode = "ABC123",
        inviteLinkToken = "hashed-token",
        createdBy = owner.id!!,
        status = status,
        createdAt = Instant.now(),
        updatedAt = Instant.now()
    )

    private fun buildGroupMember(
        group: Group,
        role: GroupMemberRole = GroupMemberRole.ADMIN,
        userId: UUID = owner.id!!
    ) = GroupMember(
        id = UUID.randomUUID(),
        group = group,
        userId = userId,
        role = role,
        status = GroupMemberStatus.ACTIVE,
        joinedAt = Instant.now()
    )

    private fun buildUser() = User(
        id = UUID.randomUUID(),
        email = "test@example.com",
        displayName = "Test User"
    )
}
