package com.devspace.fairshareapi.features.groups.service

import com.devspace.fairshareapi.core.audit.domain.AuditAction
import com.devspace.fairshareapi.core.audit.domain.AuditResourceType
import com.devspace.fairshareapi.core.audit.service.AuditLogService
import com.devspace.fairshareapi.core.exception.*
import com.devspace.fairshareapi.features.account.domain.User
import com.devspace.fairshareapi.features.account.service.UserService
import com.devspace.fairshareapi.features.groups.domain.GroupMemberRole
import com.devspace.fairshareapi.features.groups.domain.GroupStatus
import com.devspace.fairshareapi.features.groups.domain.Invitation
import com.devspace.fairshareapi.features.groups.domain.InvitationStatus
import com.devspace.fairshareapi.features.groups.dto.AcceptInvitationRequest
import com.devspace.fairshareapi.features.groups.dto.GroupDetailDTO
import com.devspace.fairshareapi.features.groups.dto.InvitationDTO
import com.devspace.fairshareapi.features.groups.dto.InviteMemberRequest
import com.devspace.fairshareapi.features.groups.repository.InvitationRepository
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Duration
import java.time.Instant
import java.util.*

@Service
class InvitationService(
    private val invitationRepository: InvitationRepository,
    private val groupMemberService: GroupMemberService,
    private val userService: UserService,
    private val auditLogService: AuditLogService,
    @param:Value($$"${app.invitation-ttl-hours}")
    private val invitationTTLHours: Long
) {

    private val logger = LoggerFactory.getLogger(javaClass)
    private val secureRandom = SecureRandom()
    private val invitationTTL: Duration
        get() = Duration.ofHours(invitationTTLHours)

    @Transactional
    fun inviteMember(groupId: UUID, request: InviteMemberRequest): InvitationDTO {
        val inviteeEmail = normalizeEmail(request.email)
        val authenticatedUser = userService.getAuthenticatedUser()
        val groupMember = groupMemberService.findGroupMember(groupId, authenticatedUser.id!!)

        validateGroupStatus(groupMember.group.status)
        validateGroupAdminRole(groupMember.role)
        groupMemberService.checkNotAlreadyMember(groupId, inviteeEmail)
        checkPendingInvitation(groupId, inviteeEmail)

        val invitationToken = generateInviteLinkToken()
        val invitation = invitationRepository.save(
            Invitation(
                group = groupMember.group,
                invitedBy = authenticatedUser.id!!,
                invitedEmail = inviteeEmail,
                token = hashToken(invitationToken),
                expiresAt = Instant.now().plus(invitationTTL)
            )
        )
        auditLog(
            authenticatedUser.id!!, groupMember.group.id!!, invitation.id!!,
            AuditAction.MEMBER_INVITED, null, invitation
        )

        logger.info("Invitation token: $invitationToken")
        // TODO: send invitation email

        return InvitationDTO(invitation, authenticatedUser)
    }

    @Transactional
    fun acceptInvitation(request: AcceptInvitationRequest): GroupDetailDTO {
        val authenticatedUser = userService.getAuthenticatedUser()
        val hashedToken = hashToken(request.token.trim())
        val invitation = invitationRepository
            .findValidPendingInvitation(hashedToken, authenticatedUser.email, Instant.now())
            ?: throw BusinessRuleException("Invitation link is invalid or expired")

        acceptInvitationLogic(invitation, authenticatedUser)

        return buildGroupDetailDTO(invitation, authenticatedUser)
    }

    private fun acceptInvitationLogic(invitation: Invitation, user: User) {
        groupMemberService.checkNotAlreadyMember(invitation.group.id!!, user.email)
        val groupMember = groupMemberService.createGroupMember(invitation.group, user.id!!, GroupMemberRole.MEMBER)
        invitation.status = InvitationStatus.ACCEPTED
        auditLog(user.id!!, invitation.group.id!!, groupMember.id!!, AuditAction.MEMBER_JOINED, null, groupMember)
        invitationRepository.save(invitation)
    }

    private fun buildGroupDetailDTO(invitation: Invitation, user: User): GroupDetailDTO {
        val groupMembers = groupMemberService.findGroupMembers(invitation.group.id!!, user.id!!)
            ?: throw GroupNotFoundException()
        val userIds = groupMembers.mapTo(mutableSetOf()) { it.userId }
        val userIdMap = userService.findAllByIds(userIds)
        val memberMap = groupMembers.map { member ->
            Pair(member, userIdMap[member.userId] ?: throw UserNotFoundException())
        }
        return GroupDetailDTO(
            group = invitation.group,
            owner = userIdMap[invitation.group.createdBy] ?: throw UserNotFoundException(),
            members = memberMap,
            inviteInfo = null
        )
    }

    private fun validateGroupStatus(groupStatus: GroupStatus) {
        if (groupStatus != GroupStatus.ACTIVE) throw BusinessRuleException("Group is not ACTIVE")
    }

    private fun validateGroupAdminRole(groupMemberRole: GroupMemberRole) {
        if (groupMemberRole != GroupMemberRole.ADMIN) throw AccessDeniedException()
    }

    private fun checkPendingInvitation(groupId: UUID, inviteeEmail: String) {
        if (invitationRepository.existsValidPendingInvitation(groupId, inviteeEmail)) {
            throw PendingInvitationException()
        }
    }

    private fun normalizeEmail(email: String): String = email.trim().lowercase()

    private fun generateInviteLinkToken(): String {
        val bytes = ByteArray(16)
        secureRandom.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private fun hashToken(rawToken: String): String {
        return MessageDigest.getInstance("SHA-256").digest(rawToken.toByteArray())
            .joinToString("") { "%02x".format(it) }
    }

    private fun auditLog(actorId: UUID, groupId: UUID, resourceId: UUID, action: AuditAction, before: Any?, after: Any?) {
        auditLogService.log(
            actorId = actorId,
            groupId = groupId,
            action = action,
            resourceType = AuditResourceType.GROUP,
            resourceId = resourceId,
            before = before,
            after = after
        )
    }
}
