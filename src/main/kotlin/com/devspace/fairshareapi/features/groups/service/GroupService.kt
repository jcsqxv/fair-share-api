package com.devspace.fairshareapi.features.groups.service

import com.devspace.fairshareapi.core.audit.domain.AuditAction
import com.devspace.fairshareapi.core.audit.domain.AuditResourceType
import com.devspace.fairshareapi.core.audit.service.AuditLogService
import com.devspace.fairshareapi.core.currency.service.ExchangeRateService
import com.devspace.fairshareapi.core.exception.GroupNotFoundException
import com.devspace.fairshareapi.core.exception.UserNotFoundException
import com.devspace.fairshareapi.features.account.service.UserService
import com.devspace.fairshareapi.features.groups.domain.Group
import com.devspace.fairshareapi.features.groups.domain.GroupMemberRole
import com.devspace.fairshareapi.features.groups.dto.CreateGroupRequest
import com.devspace.fairshareapi.features.groups.dto.GroupDetailDTO
import com.devspace.fairshareapi.features.groups.dto.GroupSummaryDTO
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
        val owner = userService.getAuthenticatedUser()
        val normalizedCurrency = request.currency.trim().uppercase()
        exchangeRateService.validateCurrencyCode(normalizedCurrency)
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
        return GroupDetailDTO(group, owner, membersList, inviteCode)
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
        val groupMembers = groupMemberService.findGroupMembers(groupId, authenticatedUserId)
            ?: throw GroupNotFoundException()
        val group = groupMembers.first().group
        val userIds = groupMembers.mapTo(mutableSetOf()) { it.userId }
        val userIdMap = userService.findAllByIds(userIds)
        val authenticatedUserRole = groupMembers.first { it.userId == authenticatedUserId }.role
        val members = groupMembers.map { member ->
            Pair(member, userIdMap[member.userId] ?: throw UserNotFoundException())
        }
        return GroupDetailDTO(
            group = group,
            owner = userIdMap[group.createdBy] ?: throw UserNotFoundException(),
            members = members,
            inviteCode = if (authenticatedUserRole == GroupMemberRole.ADMIN) group.inviteCode else null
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
}

