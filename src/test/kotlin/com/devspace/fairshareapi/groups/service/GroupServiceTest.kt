package com.devspace.fairshareapi.groups.service

import com.devspace.fairshareapi.audit.domain.AuditAction
import com.devspace.fairshareapi.audit.domain.AuditResourceType
import com.devspace.fairshareapi.audit.service.AuditLogService
import com.devspace.fairshareapi.currencies.service.ExchangeRateService
import com.devspace.fairshareapi.expenses.balances.service.BalanceService
import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.groups.domain.GroupMember
import com.devspace.fairshareapi.groups.domain.GroupStatus
import com.devspace.fairshareapi.groups.domain.MemberRole
import com.devspace.fairshareapi.groups.domain.MemberStatus
import com.devspace.fairshareapi.groups.dto.CreateGroupRequest
import com.devspace.fairshareapi.groups.dto.GroupSummaryDTO
import com.devspace.fairshareapi.groups.dto.UpdateGroupRequest
import com.devspace.fairshareapi.groups.dto.UpdateMemberRoleRequest
import com.devspace.fairshareapi.groups.repository.GroupMemberRepository
import com.devspace.fairshareapi.groups.repository.GroupRepository
import com.devspace.fairshareapi.notifications.service.NotificationService
import com.devspace.fairshareapi.shared.exception.ArchivedGroupException
import com.devspace.fairshareapi.shared.exception.BusinessRuleException
import com.devspace.fairshareapi.shared.exception.UnauthorizedException
import com.devspace.fairshareapi.shared.exception.UnsettledBalanceException
import com.devspace.fairshareapi.shared.exception.UnsupportedCurrencyException
import com.devspace.fairshareapi.shared.storage.ImageUrls
import com.devspace.fairshareapi.users.domain.User
import com.devspace.fairshareapi.users.service.UserService
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.doNothing
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.time.Instant

class GroupServiceTest {
    private val groupRepository: GroupRepository = mock()
    private val groupMemberRepository: GroupMemberRepository = mock()
    private val userService: UserService = mock()
    private val exchangeRateService: ExchangeRateService = mock()
    private val auditLogService: AuditLogService = mock()
    private val balanceService: BalanceService = mock()
    private val notificationService: NotificationService = mock()
    private lateinit var service: GroupService

    private val owner = buildUser()

    @BeforeEach
    fun setup() {
        service =
            GroupService(
                groupRepository,
                groupMemberRepository,
                userService,
                exchangeRateService,
                auditLogService,
                balanceService,
                notificationService,
                ImageUrls(mock()),
            )
        whenever(userService.getAuthenticatedUser()).thenReturn(owner)
        whenever(userService.getAuthenticatedUserId()).thenReturn(owner.id)
    }

    @Test
    fun `createGroup saves group and returns GroupDetailDTO`() {
        doNothing().`when`(exchangeRateService).validateCurrencyCode("USD")
        whenever(groupRepository.save(any<Group>())).thenAnswer { it.arguments[0] as Group }
        whenever(groupMemberRepository.save(any<GroupMember>())).thenAnswer { it.arguments[0] as GroupMember }

        val result = service.createGroup(buildRequest())
        val savedGroupCaptor = argumentCaptor<Group>()
        verify(groupRepository).save(savedGroupCaptor.capture())
        val savedGroup = savedGroupCaptor.firstValue

        assertThat(result.id).isEqualTo(savedGroup.id)
        assertThat(result.name).isEqualTo(savedGroup.name)
        assertThat(result.currency).isEqualTo(savedGroup.currency)
        assertThat(result.activeMembers).hasSize(1)
        assertThat(result.activeMembers.first().displayName).isEqualTo(owner.displayName)
        assertThat(result.createdBy.displayName).isEqualTo(owner.displayName)
        verify(auditLogService).log(
            eq(savedGroup.id),
            eq(AuditAction.GROUP_CREATED),
            eq(AuditResourceType.GROUP),
            eq(savedGroup.id),
            anyOrNull(),
            anyOrNull(),
        )
    }

    @Test
    fun `createGroup throws UnsupportedCurrencyException for unsupported currency`() {
        whenever(exchangeRateService.validateCurrencyCode("XYZ"))
            .thenThrow(UnsupportedCurrencyException("XYZ"))

        assertThrows<UnsupportedCurrencyException> {
            service.createGroup(buildRequest(currency = "XYZ"))
        }
    }

    @Test
    fun `createGroup sets caller as ADMIN member`() {
        doNothing().`when`(exchangeRateService).validateCurrencyCode("USD")
        whenever(groupRepository.save(any<Group>())).thenAnswer { it.arguments[0] as Group }
        whenever(groupMemberRepository.save(any<GroupMember>())).thenAnswer { it.arguments[0] as GroupMember }

        val result = service.createGroup(buildRequest())

        assertThat(result.activeMembers.first().role).isEqualTo(MemberRole.ADMIN)
    }

    @Test
    fun `getGroups returns list of GroupSummaryDTO for authenticated user`() {
        val group = buildGroup()
        val member1 = buildGroupMember(group, MemberRole.ADMIN, owner)
        val member2 = buildGroupMember(group, MemberRole.MEMBER, buildUser())
        whenever(
            groupMemberRepository.findAllWithUserByGroupIdAndStatus(eq(group.id), anyOrNull()),
        ).thenReturn(listOf(member1, member2))
        whenever(groupRepository.findGroupSummariesByUserId(owner.id)).thenReturn(
            listOf(
                GroupSummaryDTO(
                    group.id,
                    group.name,
                    group.description,
                    group.currency,
                    group.status,
                    2L,
                    group.createdAt,
                ),
            ),
        )

        val result = service.getGroups()

        assertThat(result).hasSize(1)
        assertThat(result.first().id).isEqualTo(group.id)
        assertThat(result.first().activeMembers).isEqualTo(2L)
    }

    @Test
    fun `getGroups returns empty list when user has no active group memberships`() {
        whenever(groupRepository.findGroupSummariesByUserId(owner.id)).thenReturn(emptyList())

        val result = service.getGroups()

        assertThat(result).isEmpty()
    }

    @Test
    fun `getGroup returns GroupDetailDTO for active member`() {
        val group = buildGroup()
        val newMember = buildGroupMember(group, MemberRole.ADMIN, owner)
        whenever(
            groupMemberRepository.findAllWithUserByGroupIdAndStatus(eq(group.id), anyOrNull()),
        ).thenReturn(listOf(newMember))
        whenever(
            groupMemberRepository.findByGroupIdAndUserIdAndStatus(eq(group.id), eq(owner.id), anyOrNull()),
        ).thenReturn(newMember)
        whenever(groupRepository.findByIdWithCreatedBy(group.id)).thenReturn(group)

        val result = service.getGroup(group.id)

        assertThat(result.id).isEqualTo(group.id)
        assertThat(result.activeMembers).hasSize(1)
    }

    @Test
    fun `getGroup throws UnauthorizedException for non-member`() {
        val group = buildGroup()
        whenever(groupRepository.findByIdWithCreatedBy(group.id)).thenReturn(group)

        assertThrows<UnauthorizedException> {
            service.getGroup(group.id)
        }
    }

    @Test
    fun `updateGroupInfo returns current group when no updates provided`() {
        val group = buildGroup()
        val newMember = buildGroupMember(group, MemberRole.ADMIN, owner)
        whenever(
            groupMemberRepository.findAllWithUserByGroupIdAndStatus(eq(group.id), anyOrNull()),
        ).thenReturn(listOf(newMember))
        whenever(
            groupMemberRepository.findByGroupIdAndUserIdAndStatus(eq(group.id), eq(owner.id), anyOrNull()),
        ).thenReturn(newMember)
        whenever(groupRepository.findByIdWithCreatedBy(group.id)).thenReturn(group)

        val result = service.updateGroupInfo(group.id, UpdateGroupRequest(null, null, null))

        assertThat(result.id).isEqualTo(group.id)
        verify(groupRepository, never()).save(anyOrNull())
    }

    @Test
    fun `updateGroupInfo updates name and saves group`() {
        val group = buildGroup()
        val newMember = buildGroupMember(group, MemberRole.ADMIN, owner)
        whenever(
            groupMemberRepository.findAllWithUserByGroupIdAndStatus(eq(group.id), anyOrNull()),
        ).thenReturn(listOf(newMember))
        whenever(
            groupMemberRepository.findByGroupIdAndUserIdAndStatus(eq(group.id), eq(owner.id), anyOrNull()),
        ).thenReturn(newMember)
        whenever(groupRepository.findByIdWithCreatedBy(group.id)).thenReturn(group)
        whenever(groupRepository.save(any<Group>())).thenAnswer { it.arguments[0] as Group }
        whenever(groupMemberRepository.save(any<GroupMember>())).thenAnswer { it.arguments[0] as GroupMember }

        val result = service.updateGroupInfo(group.id, UpdateGroupRequest(name = "New Name", null, null))

        assertThat(result.name).isEqualTo("New Name")
        verify(groupRepository).save(anyOrNull())
        verify(auditLogService).log(
            eq(group.id),
            eq(AuditAction.GROUP_UPDATED),
            eq(AuditResourceType.GROUP),
            eq(group.id),
            anyOrNull(),
            anyOrNull(),
        )
    }

    @Test
    fun `updateGroupInfo throws UnauthorizedException for MEMBER caller`() {
        val group = buildGroup()
        val newMember = buildGroupMember(group, MemberRole.MEMBER, owner)
        whenever(
            groupMemberRepository.findAllWithUserByGroupIdAndStatus(eq(group.id), anyOrNull()),
        ).thenReturn(listOf(newMember))
        whenever(
            groupMemberRepository.findByGroupIdAndUserIdAndStatus(eq(group.id), eq(owner.id), anyOrNull()),
        ).thenReturn(newMember)
        whenever(groupRepository.findByIdWithCreatedBy(group.id)).thenReturn(group)

        assertThrows<UnauthorizedException> {
            service.updateGroupInfo(group.id, UpdateGroupRequest(name = "New Name", null, null))
        }

        verify(groupRepository, never()).save(anyOrNull())
    }

    @Test
    fun `updateGroupInfo throws ArchivedGroupException for archived group`() {
        val group = buildGroup(status = GroupStatus.ARCHIVED)
        val newMember = buildGroupMember(group, MemberRole.ADMIN, owner)
        whenever(
            groupMemberRepository.findAllWithUserByGroupIdAndStatus(eq(group.id), anyOrNull()),
        ).thenReturn(listOf(newMember))
        whenever(
            groupMemberRepository.findByGroupIdAndUserIdAndStatus(eq(group.id), eq(owner.id), anyOrNull()),
        ).thenReturn(newMember)
        whenever(groupRepository.findByIdWithCreatedBy(group.id)).thenReturn(group)

        assertThrows<ArchivedGroupException> {
            service.updateGroupInfo(group.id, UpdateGroupRequest(name = "New Name", null, null))
        }

        verify(groupRepository, never()).save(anyOrNull())
    }

    @Test
    fun `updateGroupInfo throws UnauthorizedException for non-member`() {
        val group = buildGroup()
        whenever(groupRepository.findByIdWithCreatedBy(group.id)).thenReturn(group)

        assertThrows<UnauthorizedException> {
            service.updateGroupInfo(group.id, UpdateGroupRequest(name = "New Name", null, null))
        }
    }

    @Test
    fun `archiveGroup sets status to ARCHIVED`() {
        val group = buildGroup(status = GroupStatus.ACTIVE)
        val newMember = buildGroupMember(group, MemberRole.ADMIN, owner)
        whenever(
            groupMemberRepository.findAllWithUserByGroupIdAndStatus(eq(group.id), anyOrNull()),
        ).thenReturn(listOf(newMember))
        whenever(
            groupMemberRepository.findRoleByGroupIdAndUserIdAndStatus(eq(group.id), eq(owner.id), anyOrNull()),
        ).thenReturn(newMember.role)
        whenever(groupRepository.findByIdForUpdate(group.id)).thenReturn(group)
        whenever(groupRepository.save(any<Group>())).thenAnswer { it.arguments[0] as Group }
        whenever(groupMemberRepository.save(any<GroupMember>())).thenAnswer { it.arguments[0] as GroupMember }

        service.archiveGroup(group.id)

        assertThat(group.status).isEqualTo(GroupStatus.ARCHIVED)
        verify(groupRepository).save(anyOrNull())
    }

    @Test
    fun `archiveGroup throws UnauthorizedException for MEMBER caller`() {
        val group = buildGroup(status = GroupStatus.ACTIVE)
        val newMember = buildGroupMember(group, MemberRole.MEMBER, owner)
        whenever(
            groupMemberRepository.findAllWithUserByGroupIdAndStatus(eq(group.id), anyOrNull()),
        ).thenReturn(listOf(newMember))
        whenever(
            groupMemberRepository.findRoleByGroupIdAndUserIdAndStatus(eq(group.id), eq(owner.id), anyOrNull()),
        ).thenReturn(newMember.role)
        whenever(groupRepository.findByIdForUpdate(group.id)).thenReturn(group)

        assertThrows<UnauthorizedException> {
            service.archiveGroup(group.id)
        }
    }

    @Test
    fun `archiveGroup throws ArchivedGroupException when group already archived`() {
        val group = buildGroup(status = GroupStatus.ARCHIVED)
        val newMember = buildGroupMember(group, MemberRole.ADMIN, owner)
        whenever(
            groupMemberRepository.findAllWithUserByGroupIdAndStatus(eq(group.id), anyOrNull()),
        ).thenReturn(listOf(newMember))
        whenever(
            groupMemberRepository.findRoleByGroupIdAndUserIdAndStatus(eq(group.id), eq(owner.id), anyOrNull()),
        ).thenReturn(newMember.role)
        whenever(groupRepository.findByIdForUpdate(group.id)).thenReturn(group)

        assertThrows<ArchivedGroupException> {
            service.archiveGroup(group.id)
        }
    }

    @Test
    fun `reactivateGroup sets status to ACTIVE`() {
        val group = buildGroup(status = GroupStatus.ARCHIVED)
        val newMember = buildGroupMember(group, MemberRole.ADMIN, owner)
        whenever(
            groupMemberRepository.findAllWithUserByGroupIdAndStatus(eq(group.id), anyOrNull()),
        ).thenReturn(listOf(newMember))
        whenever(
            groupMemberRepository.findRoleByGroupIdAndUserIdAndStatus(eq(group.id), eq(owner.id), anyOrNull()),
        ).thenReturn(newMember.role)
        whenever(groupRepository.findByIdForUpdate(group.id)).thenReturn(group)
        whenever(groupRepository.save(any<Group>())).thenAnswer { it.arguments[0] as Group }
        whenever(groupMemberRepository.save(any<GroupMember>())).thenAnswer { it.arguments[0] as GroupMember }

        service.reactivateGroup(group.id)

        assertThat(group.status).isEqualTo(GroupStatus.ACTIVE)
        verify(groupRepository).save(anyOrNull())
    }

    @Test
    fun `reactivateGroup throws UnauthorizedException for MEMBER caller`() {
        val group = buildGroup(status = GroupStatus.ARCHIVED)
        val newMember = buildGroupMember(group, MemberRole.MEMBER, owner)
        whenever(
            groupMemberRepository.findAllWithUserByGroupIdAndStatus(eq(group.id), anyOrNull()),
        ).thenReturn(listOf(newMember))
        whenever(
            groupMemberRepository.findRoleByGroupIdAndUserIdAndStatus(eq(group.id), eq(owner.id), anyOrNull()),
        ).thenReturn(newMember.role)
        whenever(groupRepository.findByIdForUpdate(group.id)).thenReturn(group)

        assertThrows<UnauthorizedException> {
            service.reactivateGroup(group.id)
        }
    }

    @Test
    fun `reactivateGroup throws BusinessRuleException when group already active`() {
        val group = buildGroup(status = GroupStatus.ACTIVE)
        val newMember = buildGroupMember(group, MemberRole.ADMIN, owner)
        whenever(
            groupMemberRepository.findAllWithUserByGroupIdAndStatus(eq(group.id), anyOrNull()),
        ).thenReturn(listOf(newMember))
        whenever(
            groupMemberRepository.findRoleByGroupIdAndUserIdAndStatus(eq(group.id), eq(owner.id), anyOrNull()),
        ).thenReturn(newMember.role)
        whenever(groupRepository.findByIdForUpdate(group.id)).thenReturn(group)

        assertThrows<BusinessRuleException> {
            service.reactivateGroup(group.id)
        }
    }

    @Test
    fun `getGroupMembers returns all sorted members for active member caller`() {
        val group = buildGroup()
        val member1 = buildGroupMember(group, MemberRole.ADMIN, owner)
        val member2 = buildGroupMember(group, MemberRole.MEMBER, buildUser()).apply { status = MemberStatus.LEFT }

        whenever(groupMemberRepository.findAllWithUserByGroupIdSorted(group.id))
            .thenReturn(listOf(member1, member2))

        val result = service.getGroupMembers(group.id)

        assertThat(result).hasSize(2)
        assertThat(result[0].userId).isEqualTo(member1.user.id)
        assertThat(result[1].userId).isEqualTo(member2.user.id)
    }

    @Test
    fun `getGroupMembers throws UnauthorizedException if caller is not active member`() {
        val group = buildGroup()
        val leftMember = buildGroupMember(group, MemberRole.MEMBER, owner).apply { status = MemberStatus.LEFT }

        whenever(groupMemberRepository.findAllWithUserByGroupIdSorted(group.id))
            .thenReturn(listOf(leftMember))

        assertThrows<UnauthorizedException> {
            service.getGroupMembers(group.id)
        }
    }

    @Test
    fun `updateMemberRole allows admin to promote active member`() {
        val group = buildGroup()
        val caller = buildGroupMember(group, MemberRole.ADMIN, owner)
        val targetUser = buildUser()
        val targetMember = buildGroupMember(group, MemberRole.MEMBER, targetUser)

        whenever(groupRepository.findByIdForUpdate(group.id)).thenReturn(group)
        whenever(groupMemberRepository.findRoleByGroupIdAndUserIdAndStatus(group.id, owner.id, MemberStatus.ACTIVE))
            .thenReturn(caller.role)
        whenever(groupMemberRepository.existsByGroupIdAndUserIdAndStatus(group.id, owner.id, MemberStatus.ACTIVE))
            .thenReturn(true)
        whenever(groupMemberRepository.findAllWithUserByGroupIdAndStatus(eq(group.id), eq(MemberStatus.ACTIVE)))
            .thenReturn(listOf(caller, targetMember))
        whenever(groupMemberRepository.save(any<GroupMember>())).thenAnswer { it.arguments[0] as GroupMember }

        val request = UpdateMemberRoleRequest(role = MemberRole.ADMIN)
        val result = service.updateMemberRole(group.id, targetUser.id, request)

        assertThat(result.role).isEqualTo(MemberRole.ADMIN)
        verify(groupMemberRepository).save(anyOrNull())
        verify(
            auditLogService,
        ).log(
            eq(group.id),
            eq(AuditAction.MEMBER_ROLE_CHANGED),
            eq(AuditResourceType.MEMBER),
            eq(targetUser.id),
            anyOrNull(),
            anyOrNull(),
        )
    }

    @Test
    fun `updateMemberRole allows admin to demote another admin when multiple admins exist`() {
        val group = buildGroup()
        val caller = buildGroupMember(group, MemberRole.ADMIN, owner)
        val targetUser = buildUser()
        val targetMember = buildGroupMember(group, MemberRole.ADMIN, targetUser)

        whenever(groupRepository.findByIdForUpdate(group.id)).thenReturn(group)
        whenever(groupMemberRepository.findRoleByGroupIdAndUserIdAndStatus(group.id, owner.id, MemberStatus.ACTIVE))
            .thenReturn(caller.role)
        whenever(groupMemberRepository.existsByGroupIdAndUserIdAndStatus(group.id, owner.id, MemberStatus.ACTIVE))
            .thenReturn(true)
        whenever(groupMemberRepository.findAllWithUserByGroupIdAndStatus(eq(group.id), eq(MemberStatus.ACTIVE)))
            .thenReturn(listOf(caller, targetMember))
        whenever(groupMemberRepository.save(any<GroupMember>())).thenAnswer { it.arguments[0] as GroupMember }

        val request = UpdateMemberRoleRequest(role = MemberRole.MEMBER)
        val result = service.updateMemberRole(group.id, targetUser.id, request)

        assertThat(result.role).isEqualTo(MemberRole.MEMBER)
        verify(groupMemberRepository).save(anyOrNull())
        verify(
            auditLogService,
        ).log(
            eq(group.id),
            eq(AuditAction.MEMBER_ROLE_CHANGED),
            eq(AuditResourceType.MEMBER),
            eq(targetUser.id),
            anyOrNull(),
            anyOrNull(),
        )
    }

    @Test
    fun `updateMemberRole prevents demoting last admin`() {
        val group = buildGroup()
        val caller = buildGroupMember(group, MemberRole.ADMIN, owner)

        whenever(groupRepository.findByIdForUpdate(group.id)).thenReturn(group)
        whenever(groupMemberRepository.findRoleByGroupIdAndUserIdAndStatus(group.id, owner.id, MemberStatus.ACTIVE))
            .thenReturn(caller.role)
        whenever(groupMemberRepository.existsByGroupIdAndUserIdAndStatus(group.id, owner.id, MemberStatus.ACTIVE))
            .thenReturn(true)
        whenever(groupMemberRepository.findAllWithUserByGroupIdAndStatus(eq(group.id), eq(MemberStatus.ACTIVE)))
            .thenReturn(listOf(caller))

        val request = UpdateMemberRoleRequest(role = MemberRole.MEMBER)

        val ex =
            assertThrows<BusinessRuleException> {
                service.updateMemberRole(group.id, owner.id, request)
            }
        assertThat(ex.message).contains("Cannot demote the last admin")
        verify(groupMemberRepository, never()).save(anyOrNull())
    }

    @Test
    fun `updateMemberRole prevents changing role of non-active member`() {
        val group = buildGroup()
        val caller = buildGroupMember(group, MemberRole.ADMIN, owner)
        val targetUser = buildUser()

        whenever(groupRepository.findByIdForUpdate(group.id)).thenReturn(group)
        whenever(groupMemberRepository.findRoleByGroupIdAndUserIdAndStatus(group.id, owner.id, MemberStatus.ACTIVE))
            .thenReturn(caller.role)
        whenever(groupMemberRepository.existsByGroupIdAndUserIdAndStatus(group.id, owner.id, MemberStatus.ACTIVE))
            .thenReturn(true)
        whenever(groupMemberRepository.findAllWithUserByGroupIdAndStatus(eq(group.id), eq(MemberStatus.ACTIVE)))
            .thenReturn(listOf(caller))

        val request = UpdateMemberRoleRequest(role = MemberRole.ADMIN)

        val ex =
            assertThrows<BusinessRuleException> {
                service.updateMemberRole(group.id, targetUser.id, request)
            }
        assertThat(ex.message).contains("User is not an active member")
    }

    @Test
    fun `updateMemberRole throws UnauthorizedException for non-admin caller`() {
        val group = buildGroup()
        val caller = buildGroupMember(group, MemberRole.MEMBER, owner)
        val targetUser = buildUser()

        whenever(groupRepository.findByIdForUpdate(group.id)).thenReturn(group)
        whenever(groupMemberRepository.findRoleByGroupIdAndUserIdAndStatus(group.id, owner.id, MemberStatus.ACTIVE))
            .thenReturn(caller.role)
        whenever(groupMemberRepository.existsByGroupIdAndUserIdAndStatus(group.id, owner.id, MemberStatus.ACTIVE))
            .thenReturn(true)
        whenever(groupMemberRepository.findAllWithUserByGroupIdAndStatus(eq(group.id), eq(MemberStatus.ACTIVE)))
            .thenReturn(listOf(caller))

        val request = UpdateMemberRoleRequest(role = MemberRole.ADMIN)
        assertThrows<UnauthorizedException> {
            service.updateMemberRole(group.id, targetUser.id, request)
        }
    }

    @Test
    fun `removeMember succeeds when balance is zero`() {
        val group = buildGroup()
        val caller = buildGroupMember(group, MemberRole.ADMIN, owner)
        val targetUser = buildUser()
        val targetMember = buildGroupMember(group, MemberRole.MEMBER, targetUser)

        whenever(groupRepository.findByIdForUpdate(group.id)).thenReturn(group)
        whenever(groupMemberRepository.findRoleByGroupIdAndUserIdAndStatus(group.id, owner.id, MemberStatus.ACTIVE))
            .thenReturn(caller.role)
        whenever(groupMemberRepository.existsByGroupIdAndUserIdAndStatus(group.id, owner.id, MemberStatus.ACTIVE))
            .thenReturn(true)
        whenever(groupMemberRepository.findAllWithUserByGroupIdAndStatus(eq(group.id), eq(MemberStatus.ACTIVE)))
            .thenReturn(listOf(caller, targetMember))
        whenever(balanceService.getDerivedBalance(any(), any())).thenReturn(0L)

        service.removeMember(group.id, targetUser.id)

        verify(groupMemberRepository).save(any<GroupMember>())
        assertThat(targetMember.status).isEqualTo(MemberStatus.REMOVED)
        assertThat(targetMember.leftAt).isNotNull()
    }

    @Test
    fun `removeMember throws UnsettledBalanceException when balance is non-zero`() {
        val group = buildGroup()
        val caller = buildGroupMember(group, MemberRole.ADMIN, owner)
        val targetUser = buildUser()
        val targetMember = buildGroupMember(group, MemberRole.MEMBER, targetUser)

        whenever(groupRepository.findByIdForUpdate(group.id)).thenReturn(group)
        whenever(groupMemberRepository.findRoleByGroupIdAndUserIdAndStatus(group.id, owner.id, MemberStatus.ACTIVE))
            .thenReturn(caller.role)
        whenever(groupMemberRepository.existsByGroupIdAndUserIdAndStatus(group.id, owner.id, MemberStatus.ACTIVE))
            .thenReturn(true)
        whenever(groupMemberRepository.findAllWithUserByGroupIdAndStatus(eq(group.id), eq(MemberStatus.ACTIVE)))
            .thenReturn(listOf(caller, targetMember))
        whenever(balanceService.getDerivedBalance(any(), any())).thenReturn(100L)

        assertThrows<UnsettledBalanceException> {
            service.removeMember(group.id, targetUser.id)
        }
        verify(groupMemberRepository, never()).save(any<GroupMember>())
    }

    @Test
    fun `leaveGroup throws BusinessRuleException when caller is last admin`() {
        val group = buildGroup()
        val caller = buildGroupMember(group, MemberRole.ADMIN, owner)

        whenever(groupRepository.findByIdForUpdate(group.id)).thenReturn(group)
        whenever(groupMemberRepository.findRoleByGroupIdAndUserIdAndStatus(group.id, owner.id, MemberStatus.ACTIVE))
            .thenReturn(caller.role)
        whenever(groupMemberRepository.existsByGroupIdAndUserIdAndStatus(group.id, owner.id, MemberStatus.ACTIVE))
            .thenReturn(true)
        whenever(groupMemberRepository.findAllWithUserByGroupIdAndStatus(eq(group.id), eq(MemberStatus.ACTIVE)))
            .thenReturn(listOf(caller))

        assertThrows<BusinessRuleException> {
            service.leaveGroup(group.id)
        }
    }

    @Test
    fun `leaveGroup succeeds when balance is zero and caller is not last admin`() {
        val group = buildGroup()
        val caller = buildGroupMember(group, MemberRole.MEMBER, owner)
        val adminMember = buildGroupMember(group, MemberRole.ADMIN, buildUser())

        whenever(groupRepository.findByIdForUpdate(group.id)).thenReturn(group)
        whenever(groupMemberRepository.findRoleByGroupIdAndUserIdAndStatus(group.id, owner.id, MemberStatus.ACTIVE))
            .thenReturn(caller.role)
        whenever(groupMemberRepository.existsByGroupIdAndUserIdAndStatus(group.id, owner.id, MemberStatus.ACTIVE))
            .thenReturn(true)
        whenever(groupMemberRepository.findAllWithUserByGroupIdAndStatus(eq(group.id), eq(MemberStatus.ACTIVE)))
            .thenReturn(listOf(caller, adminMember))
        whenever(balanceService.getDerivedBalance(any(), any())).thenReturn(0L)

        service.leaveGroup(group.id)

        verify(groupMemberRepository).save(any<GroupMember>())
        assertThat(caller.status).isEqualTo(MemberStatus.LEFT)
        assertThat(caller.leftAt).isNotNull()
    }

    private fun buildRequest(currency: String = "USD") =
        CreateGroupRequest(
            name = "Test Group",
            description = null,
            currency = currency,
            endDate = null,
        )

    private fun buildGroup(status: GroupStatus = GroupStatus.ACTIVE) =
        Group(
            name = "Test Group",
            currency = "USD",
            createdBy = owner,
            status = status,
            createdAt = Instant.now(),
            updatedAt = Instant.now(),
        )

    private fun buildGroupMember(
        group: Group,
        role: MemberRole = MemberRole.ADMIN,
        user: User = owner,
    ) = GroupMember(
        group = group,
        user = user,
        role = role,
        status = MemberStatus.ACTIVE,
        joinedAt = Instant.now(),
    )

    private fun buildUser() =
        User(
            email = "test@example.com",
            displayName = "Test User",
        )
}
