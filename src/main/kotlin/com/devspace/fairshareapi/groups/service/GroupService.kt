package com.devspace.fairshareapi.groups.service

import com.devspace.fairshareapi.audit.domain.AuditAction
import com.devspace.fairshareapi.audit.domain.AuditResourceType
import com.devspace.fairshareapi.audit.service.AuditLogService
import com.devspace.fairshareapi.currencies.service.ExchangeRateService
import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.groups.domain.GroupMember
import com.devspace.fairshareapi.groups.domain.GroupStatus
import com.devspace.fairshareapi.groups.domain.MemberRole
import com.devspace.fairshareapi.groups.domain.MemberStatus
import com.devspace.fairshareapi.groups.dto.CreateGroupRequest
import com.devspace.fairshareapi.groups.dto.GroupDetailDTO
import com.devspace.fairshareapi.groups.dto.GroupMemberDTO
import com.devspace.fairshareapi.groups.dto.GroupSummaryDTO
import com.devspace.fairshareapi.groups.dto.UpdateGroupRequest
import com.devspace.fairshareapi.groups.dto.UpdateMemberRoleRequest
import com.devspace.fairshareapi.groups.dto.toDTO
import com.devspace.fairshareapi.groups.dto.toDetailDTO
import com.devspace.fairshareapi.groups.repository.GroupMemberRepository
import com.devspace.fairshareapi.groups.repository.GroupRepository
import com.devspace.fairshareapi.shared.exception.BusinessRuleException
import com.devspace.fairshareapi.shared.exception.GroupNotFoundException
import com.devspace.fairshareapi.shared.exception.UnauthorizedException
import com.devspace.fairshareapi.users.service.UserService
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@Service
class GroupService(
    private val groupRepository: GroupRepository,
    private val groupMemberRepository: GroupMemberRepository,
    private val userService: UserService,
    private val exchangeRateService: ExchangeRateService,
    private val auditLogService: AuditLogService,
) {
    @Transactional
    fun createGroup(request: CreateGroupRequest): GroupDetailDTO {
        val normalizedCurrency = request.currency.trim().uppercase()
        exchangeRateService.validateCurrencyCode(normalizedCurrency)

        val user = userService.getAuthenticatedUser()

        val group =
            groupRepository.save(
                Group(
                    name = request.name.trim(),
                    description = request.description?.trim(),
                    currency = normalizedCurrency,
                    createdBy = user,
                    endDate = request.endDate,
                ),
            )

        val member =
            groupMemberRepository.save(
                GroupMember(
                    group = group,
                    user = user,
                    role = MemberRole.ADMIN,
                    status = MemberStatus.ACTIVE,
                ),
            )

        auditLog(group, AuditAction.GROUP_CREATED, null, group.toSnapshot())
        return group.toDetailDTO(listOf(member))
    }

    @Transactional(readOnly = true)
    fun getGroups(): List<GroupSummaryDTO> {
        val userId = userService.getAuthenticatedUserId()
        return groupRepository.findGroupSummariesByUserId(userId)
    }

    @Transactional(readOnly = true)
    fun getGroup(groupId: UUID): GroupDetailDTO {
        val userId = userService.getAuthenticatedUserId()
        val group = groupRepository.findByIdWithCreatedBy(groupId) ?: throw GroupNotFoundException(groupId)

        val activeMembers = getActiveGroupMembers(groupId)

        if (activeMembers.none { it.user.id == userId }) {
            throw UnauthorizedException("You do not have access to view this group.")
        }

        return group.toDetailDTO(activeMembers)
    }

    @Transactional
    fun updateGroupInfo(
        groupId: UUID,
        request: UpdateGroupRequest,
    ): GroupDetailDTO {
        val userId = userService.getAuthenticatedUserId()

        if (request.name == null && request.description == null && request.endDate == null) {
            return getGroup(groupId)
        }

        val group = groupRepository.findByIdWithCreatedBy(groupId) ?: throw GroupNotFoundException(groupId)
        val activeMembers = getActiveGroupMembers(groupId)
        validateAdminFromMembers(activeMembers, userId)
        validateGroupStatus(group.status, GroupStatus.ACTIVE)

        val beforeSnapshot = group.toSnapshot()

        request.name?.let { group.name = it.trim() }
        request.description?.let { group.description = it.trim() }
        request.endDate?.let { group.endDate = it }

        val updatedGroup = groupRepository.save(group)
        auditLog(group, AuditAction.GROUP_UPDATED, beforeSnapshot, updatedGroup.toSnapshot())

        return updatedGroup.toDetailDTO(activeMembers)
    }

    @Transactional
    fun archiveGroup(groupId: UUID) {
        updateGroupStatus(groupId, GroupStatus.ACTIVE, GroupStatus.ARCHIVED, AuditAction.GROUP_ARCHIVED)
    }

    @Transactional
    fun reactivateGroup(groupId: UUID) {
        updateGroupStatus(groupId, GroupStatus.ARCHIVED, GroupStatus.ACTIVE, AuditAction.GROUP_REACTIVATED)
    }

    @Transactional(readOnly = true)
    fun getGroupMembers(groupId: UUID): List<GroupMemberDTO> {
        val userId = userService.getAuthenticatedUserId()

        val allMembers = groupMemberRepository.findAllWithUserByGroupIdSorted(groupId)

        val isActiveMember = allMembers.any { it.user.id == userId && it.status == MemberStatus.ACTIVE }
        if (!isActiveMember) {
            throw UnauthorizedException("You are not an active member of this group.")
        }

        return allMembers.map { it.toDTO() }
    }

    @Transactional
    fun updateMemberRole(
        groupId: UUID,
        targetUserId: UUID,
        request: UpdateMemberRoleRequest,
    ): GroupMemberDTO {
        val callerId = userService.getAuthenticatedUserId()

        val group = groupRepository.findById(groupId).orElseThrow { GroupNotFoundException(groupId) }
        validateGroupStatus(group.status, GroupStatus.ACTIVE)

        val activeMembers = getActiveGroupMembers(groupId)

        // 1. Validate caller is an active ADMIN
        val callerMember =
            activeMembers.find { it.user.id == callerId }
                ?: throw UnauthorizedException("You are not an active member of this group.")
        if (callerMember.role != MemberRole.ADMIN) {
            throw UnauthorizedException("Admin access required to modify group details.")
        }

        // 2. Validate target is an active member
        val targetMember =
            activeMembers.find { it.user.id == targetUserId }
                ?: throw BusinessRuleException("User is not an active member of this group.")

        if (targetMember.role == request.role) {
            return targetMember.toDTO()
        }

        // 3. Block demoting the last admin
        if (targetMember.role == MemberRole.ADMIN && request.role == MemberRole.MEMBER) {
            val adminCount = activeMembers.count { it.role == MemberRole.ADMIN }
            if (adminCount <= 1) {
                throw BusinessRuleException("Cannot demote the last admin of the group.")
            }
        }

        val beforeSnapshot = mapOf("role" to targetMember.role.name)
        targetMember.role = request.role
        val updatedMember = groupMemberRepository.save(targetMember)

        auditLogService.log(
            groupId = groupId,
            action = AuditAction.MEMBER_ROLE_CHANGED,
            resourceType = AuditResourceType.MEMBER,
            resourceId = targetMember.user.id,
            beforeState = beforeSnapshot,
            afterState = mapOf("role" to updatedMember.role.name),
        )

        return updatedMember.toDTO()
    }

    private fun updateGroupStatus(
        groupId: UUID,
        requiredStatus: GroupStatus,
        newStatus: GroupStatus,
        auditAction: AuditAction,
    ) {
        val userId = userService.getAuthenticatedUserId()
        val group = groupRepository.findById(groupId).orElseThrow { GroupNotFoundException(groupId) }

        validateAdminAccess(groupId, userId)
        validateGroupStatus(group.status, requiredStatus)

        val beforeSnapshot = group.toSnapshot()
        group.status = newStatus
        val updatedGroup = groupRepository.save(group)

        auditLog(group, auditAction, beforeSnapshot, updatedGroup.toSnapshot())
    }

    private fun getActiveGroupMembers(groupId: UUID): List<GroupMember> =
        groupMemberRepository.findAllWithUserByGroupIdAndStatus(groupId, MemberStatus.ACTIVE)

    private fun validateAdminAccess(
        groupId: UUID,
        userId: UUID,
    ) {
        val member =
            groupMemberRepository.findByGroupIdAndUserIdAndStatus(groupId, userId, MemberStatus.ACTIVE)
                ?: throw UnauthorizedException("You are not an active member of this group.")

        if (member.role != MemberRole.ADMIN) {
            throw UnauthorizedException("Admin access required to modify group details.")
        }
    }

    private fun validateAdminFromMembers(
        activeMembers: List<GroupMember>,
        userId: UUID,
    ) {
        val member =
            activeMembers.find { it.user.id == userId }
                ?: throw UnauthorizedException("You are not an active member of this group.")

        if (member.role != MemberRole.ADMIN) {
            throw UnauthorizedException("Admin access required to modify group details.")
        }
    }

    private fun validateGroupStatus(
        currentStatus: GroupStatus,
        requiredStatus: GroupStatus,
    ) {
        if (currentStatus != requiredStatus) {
            throw BusinessRuleException("Group must be $requiredStatus to perform this action.")
        }
    }

    private fun auditLog(
        group: Group,
        action: AuditAction,
        before: Map<String, Any?>?,
        after: Map<String, Any?>?,
    ) {
        auditLogService.log(
            groupId = group.id,
            action = action,
            resourceType = AuditResourceType.GROUP,
            resourceId = group.id,
            beforeState = before,
            afterState = after,
        )
    }

    private fun Group.toSnapshot(): Map<String, Any?> =
        mapOf(
            "id" to this.id,
            "name" to this.name,
            "description" to this.description,
            "currency" to this.currency,
            "status" to this.status.name,
            "endDate" to this.endDate?.toString(),
        )
}
