package com.devspace.fairshareapi.features.groups.service

import com.devspace.fairshareapi.core.audit.domain.AuditAction
import com.devspace.fairshareapi.core.audit.domain.AuditResourceType
import com.devspace.fairshareapi.core.audit.service.AuditLogService
import com.devspace.fairshareapi.core.currency.service.ExchangeRateService
import com.devspace.fairshareapi.core.exception.*
import com.devspace.fairshareapi.features.account.domain.User
import com.devspace.fairshareapi.features.account.service.UserService
import com.devspace.fairshareapi.features.groups.domain.Group
import com.devspace.fairshareapi.features.groups.domain.GroupMember
import com.devspace.fairshareapi.features.groups.domain.GroupMemberRole
import com.devspace.fairshareapi.features.groups.domain.GroupStatus
import com.devspace.fairshareapi.features.groups.dto.CreateGroupRequest
import com.devspace.fairshareapi.features.groups.dto.GroupDetailDTO
import com.devspace.fairshareapi.features.groups.dto.GroupSummaryDTO
import com.devspace.fairshareapi.features.groups.dto.UpdateGroupRequest
import com.devspace.fairshareapi.features.groups.repository.GroupRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.*

@Service
class GroupService(
    private val groupRepository: GroupRepository,
    private val userService: UserService,
    private val exchangeRateService: ExchangeRateService,
    private val groupMemberService: GroupMemberService,
    private val auditLogService: AuditLogService
) {

    private val secureRandom = SecureRandom()

    @Transactional
    fun createGroup(request: CreateGroupRequest): GroupDetailDTO {
        val normalizedCurrency = request.currency.trim().uppercase()
        exchangeRateService.validateCurrencyCode(normalizedCurrency)
        val owner = userService.getAuthenticatedUser()
        val inviteCode = generateUniqueInviteCode()
        val inviteLinkToken = generateInviteLinkToken()
        val group = groupRepository.save(
            Group(
                name = request.name.trim(),
                description = request.description?.trim(),
                currency = normalizedCurrency,
                inviteCode = inviteCode,
                inviteLinkToken = hashToken(inviteLinkToken),
                createdBy = owner.id!!,
                endDate = request.endDate
            )
        )
        val groupMember = groupMemberService.createGroupMember(group, owner.id!!, GroupMemberRole.ADMIN)
        auditLog(owner.id!!, group.id!!, AuditAction.GROUP_CREATED, null, group)
        val membersList = listOf(Pair(groupMember, owner))
        return GroupDetailDTO(group, owner, membersList, InviteInfo(inviteCode, inviteLinkToken))
    }

    @Transactional(readOnly = true)
    fun getGroups(): List<GroupSummaryDTO> {
        val authenticatedUserId = userService.getAuthenticatedUserId()
        val groupInfo = groupMemberService.getGroupInfoByUserId(authenticatedUserId)
        return groupInfo.map {
            GroupSummaryDTO(
                group = it.getGroupEntity(),
                memberCount = it.getMemberCount()
            )
        }
    }

    @Transactional(readOnly = true)
    fun getGroup(groupId: UUID): GroupDetailDTO {
        val authenticatedUserId = userService.getAuthenticatedUserId()
        return fetchGroupWithMembers(groupId, authenticatedUserId)
    }

    @Transactional
    fun updateGroupInfo(groupId: UUID, request: UpdateGroupRequest): GroupDetailDTO {
        val authenticatedUserId = userService.getAuthenticatedUserId()
        val hasUpdates = listOf(request.name, request.description, request.endDate).any { it != null }

        if (!hasUpdates) {
            return fetchGroupWithMembers(groupId, authenticatedUserId)
        }

        val authenticatedUserRole = groupMemberService.findGroupMemberRole(groupId, authenticatedUserId)
        validateGroupAdminRole(authenticatedUserRole)

        val (group, _, userIdMap, members) = fetchGroupData(groupId, authenticatedUserId)

        validateGroupStatus(group.status, GroupStatus.ACTIVE)
        val before = auditLogService.toAuditJson(group)

        group.apply {
            request.name?.let { name = it.trim() }
            request.description?.let { description = it.trim() }
            request.endDate?.let { endDate = it }
        }

        val updatedGroup = groupRepository.save(group)
        auditLog(authenticatedUserId, group.id!!, AuditAction.GROUP_UPDATED, before, updatedGroup)

        return GroupDetailDTO(
            group = updatedGroup,
            owner = userIdMap[updatedGroup.createdBy] ?: throw UserNotFoundException(),
            members = members,
            inviteInfo = InviteInfo(updatedGroup.inviteCode, updatedGroup.inviteLinkToken)
        )
    }

    @Transactional
    fun archiveGroup(groupId: UUID): GroupDetailDTO {
        return updateGroupStatus(groupId, GroupStatus.ACTIVE, GroupStatus.ARCHIVED, AuditAction.GROUP_ARCHIVED)
    }

    @Transactional
    fun reactivateGroup(groupId: UUID): GroupDetailDTO {
        return updateGroupStatus(groupId, GroupStatus.ARCHIVED, GroupStatus.ACTIVE, AuditAction.GROUP_REACTIVATED)
    }

    private fun updateGroupStatus(
        groupId: UUID,
        requiredStatus: GroupStatus,
        newStatus: GroupStatus,
        auditAction: AuditAction
    ): GroupDetailDTO {
        val authenticatedUserId = userService.getAuthenticatedUserId()
        val authenticatedUserRole = groupMemberService.findGroupMemberRole(groupId, authenticatedUserId)
        validateGroupAdminRole(authenticatedUserRole)
        val (group, _, userIdMap, members) = fetchGroupData(groupId, authenticatedUserId)

        validateGroupStatus(group.status, requiredStatus)
        val before = auditLogService.toAuditJson(group)

        group.status = newStatus
        val updatedGroup = groupRepository.save(group)
        auditLog(authenticatedUserId, group.id!!, auditAction, before, updatedGroup)

        return GroupDetailDTO(
            group = updatedGroup,
            owner = userIdMap[updatedGroup.createdBy] ?: throw UserNotFoundException(),
            members = members,
            inviteInfo = InviteInfo(updatedGroup.inviteCode, updatedGroup.inviteLinkToken)
        )
    }

    private fun validateGroupAdminRole(groupMemberRole: GroupMemberRole) {
        if (groupMemberRole != GroupMemberRole.ADMIN) throw AccessDeniedException()
    }

    private fun validateGroupStatus(groupStatus: GroupStatus, requiredStatus: GroupStatus) {
        when (requiredStatus) {
                GroupStatus.ACTIVE -> validateGroupIsActive(groupStatus)
                GroupStatus.ARCHIVED -> validateGroupIsArchived(groupStatus)
            }
    }

    private fun validateGroupIsActive(groupStatus: GroupStatus) {
        if (groupStatus != GroupStatus.ACTIVE) throw ArchivedGroupException("Invalid group status")
    }

    private fun validateGroupIsArchived(groupStatus: GroupStatus) {
        if (groupStatus != GroupStatus.ARCHIVED) throw BusinessRuleException("Invalid group status")
    }

    private fun fetchGroupData(groupId: UUID, authenticatedUserId: UUID): GroupData {
        val groupMembers = groupMemberService.findGroupMembers(groupId, authenticatedUserId)
            ?: throw GroupNotFoundException()
        val group = groupMembers.first().group
        val userIds = groupMembers.mapTo(mutableSetOf()) { it.userId }
        val userIdMap = userService.findAllByIds(userIds)
        val authenticatedUserRole = groupMembers.first { it.userId == authenticatedUserId }.role
        val members = groupMembers.map { member ->
            Pair(member, userIdMap[member.userId] ?: throw UserNotFoundException())
        }
        return GroupData(group, authenticatedUserRole, userIdMap, members)
    }

    private fun fetchGroupWithMembers(groupId: UUID, authenticatedUserId: UUID): GroupDetailDTO {
        val (group, authenticatedUserRole, userIdMap, members) = fetchGroupData(groupId, authenticatedUserId)
        return GroupDetailDTO(
            group = group,
            owner = userIdMap[group.createdBy] ?: throw UserNotFoundException(),
            members = members,
            inviteInfo = if (authenticatedUserRole == GroupMemberRole.ADMIN) InviteInfo(group.inviteCode, group.inviteLinkToken) else null
        )
    }

    private fun generateInviteCode(): String {
        val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
        return (1..6)
            .map { chars[secureRandom.nextInt(chars.length)] }
            .joinToString("")
    }

    private fun generateInviteLinkToken(): String {
        val bytes = ByteArray(32)
        secureRandom.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun generateUniqueInviteCode(): String {
        repeat(5) {
            val code = generateInviteCode()
            if (!groupRepository.existsByInviteCode(code)) return code
        }
        throw IllegalStateException("Failed to generate unique invite code after 5 retries")
    }

    private fun hashToken(rawToken: String): String {
        return MessageDigest.getInstance("SHA-256").digest(rawToken.toByteArray())
            .joinToString("") { "%02x".format(it) }
    }

    private fun auditLog(actorId: UUID, groupId: UUID, action: AuditAction, before: Any?, after: Any?) {
        auditLogService.log(
            actorId = actorId,
            groupId = groupId,
            action = action,
            resourceType = AuditResourceType.GROUP,
            resourceId = groupId,
            before = before,
            after = after
        )
    }

    private data class GroupData(
        val group: Group,
        val authenticatedUserRole: GroupMemberRole,
        val userIdMap: Map<UUID, User?>,
        val members: List<Pair<GroupMember, User>>
    )

}

