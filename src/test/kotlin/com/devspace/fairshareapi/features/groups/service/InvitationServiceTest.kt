package com.devspace.fairshareapi.features.groups.service

import com.devspace.fairshareapi.core.audit.domain.AuditAction
import com.devspace.fairshareapi.core.audit.domain.AuditResourceType
import com.devspace.fairshareapi.core.audit.service.AuditLogService
import com.devspace.fairshareapi.core.exception.*
import com.devspace.fairshareapi.features.account.domain.User
import com.devspace.fairshareapi.features.account.service.UserService
import com.devspace.fairshareapi.features.groups.domain.*
import com.devspace.fairshareapi.features.groups.dto.InviteMemberRequest
import com.devspace.fairshareapi.features.groups.repository.InvitationRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.*
import java.time.Instant
import java.util.*

class InvitationServiceTest {

    private val invitationRepository: InvitationRepository = mock()
    private val groupMemberService: GroupMemberService = mock()
    private val userService: UserService = mock()
    private val auditLogService: AuditLogService = mock()
    private lateinit var service: InvitationService

    private val authenticatedUserId = UUID.randomUUID()
    private val authenticatedUser = buildUser(authenticatedUserId)
    private val groupId = UUID.randomUUID()
    private val group = buildGroup(groupId)

    @BeforeEach
    fun setup() {
        service = InvitationService(
            invitationRepository = invitationRepository,
            groupMemberService = groupMemberService,
            userService = userService,
            auditLogService = auditLogService,
            invitationTTLHours = 48L
        )
        whenever(userService.getAuthenticatedUser()).thenReturn(authenticatedUser)
    }

    @Test
    fun `inviteMember saves invitation and returns InvitationDTO`() {
        val member = buildGroupMember(group, authenticatedUserId, GroupMemberRole.ADMIN)
        whenever(groupMemberService.findGroupMember(groupId, authenticatedUserId)).thenReturn(member)
        whenever(groupMemberService.checkNotAlreadyMember(groupId, "invitee@example.com")).then { }
        whenever(invitationRepository.existsValidPendingInvitation(groupId, "invitee@example.com")).thenReturn(false)
        whenever(invitationRepository.save(any<Invitation>())).thenAnswer { invocation ->
            val savedInvitation = invocation.arguments[0] as Invitation
            savedInvitation.apply {
                id = UUID.randomUUID()
                createdAt = Instant.now()
            }
        }

        val result = service.inviteMember(groupId, InviteMemberRequest("invitee@example.com"))

        assertThat(result.invitedEmail).isEqualTo("invitee@example.com")
        assertThat(result.groupId).isEqualTo(groupId)
        verify(invitationRepository).save(any())
        verify(auditLogService).log(any<UUID>(), any<UUID>(), any<AuditAction>(),
            any<AuditResourceType>(), any<UUID>(), isNull(), any<Invitation>())
    }

    @Test
    fun `inviteMember normalizes email to lowercase`() {
        val member = buildGroupMember(group, authenticatedUserId, GroupMemberRole.ADMIN)
        whenever(groupMemberService.findGroupMember(groupId, authenticatedUserId)).thenReturn(member)
        whenever(groupMemberService.checkNotAlreadyMember(groupId, "invitee@example.com")).then { }
        whenever(invitationRepository.existsValidPendingInvitation(groupId, "invitee@example.com")).thenReturn(false)
        whenever(invitationRepository.save(any<Invitation>())).thenAnswer { invocation ->
            val savedInvitation = invocation.arguments[0] as Invitation
            savedInvitation.apply {
                id = UUID.randomUUID()
                createdAt = Instant.now()
            }
        }

        val result = service.inviteMember(groupId, InviteMemberRequest("INVITEE@EXAMPLE.COM"))

        assertThat(result.invitedEmail).isEqualTo("invitee@example.com")
    }

    @Test
    fun `inviteMember throws AccessDeniedException for MEMBER caller`() {
        val member = buildGroupMember(group, authenticatedUserId, GroupMemberRole.MEMBER)
        whenever(groupMemberService.findGroupMember(groupId, authenticatedUserId)).thenReturn(member)

        assertThrows<AccessDeniedException> {
            service.inviteMember(groupId, InviteMemberRequest("invitee@example.com"))
        }

        verify(invitationRepository, never()).save(any())
    }

    @Test
    fun `inviteMember throws MemberNotFoundException for non-member caller`() {
        whenever(groupMemberService.findGroupMember(groupId, authenticatedUserId))
            .thenThrow(MemberNotFoundException())

        assertThrows<MemberNotFoundException> {
            service.inviteMember(groupId, InviteMemberRequest("invitee@example.com"))
        }

        verify(invitationRepository, never()).save(any())
    }

    @Test
    fun `inviteMember throws BusinessRuleException for archived group`() {
        val archivedGroup = buildGroup(groupId, status = GroupStatus.ARCHIVED)
        val member = buildGroupMember(archivedGroup, authenticatedUserId, GroupMemberRole.ADMIN)
        whenever(groupMemberService.findGroupMember(groupId, authenticatedUserId)).thenReturn(member)

        assertThrows<BusinessRuleException> {
            service.inviteMember(groupId, InviteMemberRequest("invitee@example.com"))
        }

        verify(invitationRepository, never()).save(any())
    }

    @Test
    fun `inviteMember throws MemberAlreadyExistsException when invitee is already an active member`() {
        val member = buildGroupMember(group, authenticatedUserId, GroupMemberRole.ADMIN)
        whenever(groupMemberService.findGroupMember(groupId, authenticatedUserId)).thenReturn(member)
        whenever(groupMemberService.checkNotAlreadyMember(groupId, "invitee@example.com"))
            .thenThrow(MemberAlreadyExistsException())

        assertThrows<MemberAlreadyExistsException> {
            service.inviteMember(groupId, InviteMemberRequest("invitee@example.com"))
        }

        verify(invitationRepository, never()).save(any())
    }

    @Test
    fun `inviteMember throws PendingInvitationException when pending invitation already exists`() {
        val member = buildGroupMember(group, authenticatedUserId, GroupMemberRole.ADMIN)
        whenever(groupMemberService.findGroupMember(groupId, authenticatedUserId)).thenReturn(member)
        whenever(groupMemberService.checkNotAlreadyMember(groupId, "invitee@example.com")).then { }
        whenever(invitationRepository.existsValidPendingInvitation(groupId, "invitee@example.com")).thenReturn(true)

        assertThrows<PendingInvitationException> {
            service.inviteMember(groupId, InviteMemberRequest("invitee@example.com"))
        }

        verify(invitationRepository, never()).save(any())
    }

    @Test
    fun `inviteMember sets expiresAt 48 hours from now`() {
        val member = buildGroupMember(group, authenticatedUserId, GroupMemberRole.ADMIN)
        whenever(groupMemberService.findGroupMember(groupId, authenticatedUserId)).thenReturn(member)
        whenever(groupMemberService.checkNotAlreadyMember(groupId, "invitee@example.com")).then { }
        whenever(invitationRepository.existsValidPendingInvitation(groupId, "invitee@example.com")).thenReturn(false)
        whenever(invitationRepository.save(any<Invitation>())).thenAnswer { invocation ->
            val savedInvitation = invocation.arguments[0] as Invitation
            savedInvitation.apply {
                id = UUID.randomUUID()
                createdAt = Instant.now()
            }
        }

        val before = Instant.now()
        val result = service.inviteMember(groupId, InviteMemberRequest("invitee@example.com"))
        val after = Instant.now()

        assertThat(result.expiresAt).isAfterOrEqualTo(before.plusSeconds(48 * 3600))
        assertThat(result.expiresAt).isBeforeOrEqualTo(after.plusSeconds(48 * 3600))
    }

    private fun buildGroup(id: UUID = UUID.randomUUID(), status: GroupStatus = GroupStatus.ACTIVE) = Group(
        id = id,
        name = "Test Group",
        currency = "USD",
        inviteCode = "ABC123",
        inviteLinkToken = "hashed-token",
        createdBy = authenticatedUserId,
        status = status,
        createdAt = Instant.now(),
        updatedAt = Instant.now()
    )

    private fun buildGroupMember(group: Group, userId: UUID, role: GroupMemberRole) = GroupMember(
        id = UUID.randomUUID(),
        group = group,
        userId = userId,
        role = role,
        status = GroupMemberStatus.ACTIVE,
        joinedAt = Instant.now()
    )

    private fun buildUser(id: UUID = UUID.randomUUID()) = User(
        id = id,
        email = "admin@example.com",
        displayName = "Admin User"
    )
}
