package com.devspace.fairshareapi.features.groups.service

import com.devspace.fairshareapi.core.audit.domain.AuditAction
import com.devspace.fairshareapi.core.audit.domain.AuditResourceType
import com.devspace.fairshareapi.core.audit.service.AuditLogService
import com.devspace.fairshareapi.core.exception.*
import com.devspace.fairshareapi.features.account.domain.User
import com.devspace.fairshareapi.features.account.service.UserService
import com.devspace.fairshareapi.features.groups.domain.*
import com.devspace.fairshareapi.features.groups.dto.AcceptInvitationRequest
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

    @Test
    fun `acceptInvitation accepts valid invitation and returns GroupDetailDTO`() {
        val ownerId = UUID.randomUUID()
        val groupMember = buildGroupMember(group, authenticatedUserId, GroupMemberRole.MEMBER)
        val invitation = buildInvitation(
            group = group,
            email = authenticatedUser.email,
        )

        whenever(invitationRepository.findValidPendingInvitation(any(), eq(authenticatedUser.email), any()))
            .thenReturn(invitation)
        whenever(groupMemberService.checkNotAlreadyMember(invitation.group.id!!, authenticatedUser.email)).then { }
        whenever(groupMemberService.createGroupMember(invitation.group, authenticatedUserId, GroupMemberRole.MEMBER))
            .thenReturn(groupMember)
        whenever(invitationRepository.save(any<Invitation>())).thenAnswer { invocation ->
            val inv = invocation.arguments[0] as Invitation
            inv
        }

        // buildGroupDetailDTO dependencies
//        val membersList = listOf(createdMember)
//        whenever(groupMemberService.findGroupMembers(invitation.group.id!!, authenticatedUserId)).thenReturn(membersList)
//        val ownerUser = buildUser(ownerId)
//        val memberUser = buildUser(createdMember.userId)
//        whenever(userService.findAllByIds(any())).thenReturn(mapOf(ownerId to ownerUser, createdMember.userId to memberUser))

        val result = service.acceptInvitation(AcceptInvitationRequest(token = " raw-token "))

        assertThat(result.id).isEqualTo(invitation.group.id)
        assertThat(result.members).isNotEmpty
        verify(invitationRepository).save(invitation)
        assertThat(invitation.status).isEqualTo(InvitationStatus.ACCEPTED)
        verify(auditLogService).log(any<UUID>(), any<UUID>(), eq(AuditAction.MEMBER_JOINED),
            any<AuditResourceType>(), any<UUID>(), isNull(), any<GroupMember>())
    }

    @Test
    fun `acceptInvitation throws BusinessRuleException for invalid or expired token`() {
        whenever(invitationRepository.findValidPendingInvitation(any(), eq(authenticatedUser.email), any()))
            .thenReturn(null)

        assertThrows<BusinessRuleException> {
            service.acceptInvitation(AcceptInvitationRequest(token = "invalid"))
        }

        verify(invitationRepository, times(1)).findValidPendingInvitation(any(), eq(authenticatedUser.email), any())
    }

    @Test
    fun `acceptInvitation throws MemberAlreadyExistsException when user already member`() {
        val invitation = buildInvitation(
            group = group,
            email = authenticatedUser.email,
        )

        whenever(invitationRepository.findValidPendingInvitation(any(), eq(authenticatedUser.email), any()))
            .thenReturn(invitation)
        whenever(groupMemberService.checkNotAlreadyMember(invitation.group.id!!, authenticatedUser.email))
            .thenThrow(MemberAlreadyExistsException())

        assertThrows<MemberAlreadyExistsException> {
            service.acceptInvitation(AcceptInvitationRequest(token = "token"))
        }

        verify(invitationRepository, never()).save(any())
    }

    @Test
    fun `acceptInvitation throws GroupNotFoundException when group members cannot be loaded`() {
        val invitation = buildInvitation(
            group = group,
            email = authenticatedUser.email,
        )
        whenever(invitationRepository.findValidPendingInvitation(any(), eq(authenticatedUser.email), any()))
            .thenReturn(invitation)
        whenever(groupMemberService.checkNotAlreadyMember(invitation.group.id!!, authenticatedUser.email)).then { }
        whenever(groupMemberService.createGroupMember(invitation.group, authenticatedUserId, GroupMemberRole.MEMBER))
            .thenReturn(buildGroupMember(group, authenticatedUserId, GroupMemberRole.MEMBER))

        // make findGroupMembers return null to trigger GroupNotFoundException
        whenever(groupMemberService.findGroupMembers(invitation.group.id!!, authenticatedUserId)).thenReturn(null)

        assertThrows<GroupNotFoundException> {
            service.acceptInvitation(AcceptInvitationRequest(token = "token"))
        }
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

    private fun buildInvitation(group: Group, email: String): Invitation = Invitation(
        id = UUID.randomUUID(),
        group = group,
        invitedBy = UUID.randomUUID(),
        invitedEmail = email,
        token = "hashed-token",
        status = InvitationStatus.PENDING,
        expiresAt = Instant.now().plusSeconds(3600),
        createdAt = Instant.now()
    )
}
