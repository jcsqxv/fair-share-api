package com.devspace.fairshareapi.groups.service


import com.devspace.fairshareapi.audit.domain.AuditAction
import com.devspace.fairshareapi.audit.domain.AuditResourceType
import com.devspace.fairshareapi.audit.service.AuditLogService
import com.devspace.fairshareapi.currencies.service.ExchangeRateService
import com.devspace.fairshareapi.groups.domain.*
import com.devspace.fairshareapi.groups.dto.*
import com.devspace.fairshareapi.groups.repository.GroupMemberRepository
import com.devspace.fairshareapi.groups.repository.GroupRepository
import com.devspace.fairshareapi.shared.exception.BusinessRuleException
import com.devspace.fairshareapi.shared.exception.GroupNotFoundException
import com.devspace.fairshareapi.shared.exception.MemberNotFoundException
import com.devspace.fairshareapi.shared.exception.UnauthorizedException
import com.devspace.fairshareapi.users.service.UserService
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.*

@Service
class GroupService(
    private val groupRepository: GroupRepository,
    private val groupMemberRepository: GroupMemberRepository,
    private val userService: UserService,
    private val exchangeRateService: ExchangeRateService,
    private val auditLogService: AuditLogService
) {

    @Transactional
    fun createGroup(request: CreateGroupRequest): GroupDetailDTO {
        val normalizedCurrency = request.currency.trim().uppercase()
        exchangeRateService.validateCurrencyCode(normalizedCurrency)

        val user = userService.getAuthenticatedUser()

        val group = groupRepository.save(
            Group(
                name = request.name.trim(),
                description = request.description?.trim(),
                currency = normalizedCurrency,
                createdBy = user,
                endDate = request.endDate
            )
        )

        val member = groupMemberRepository.save(
            GroupMember(
                group = group,
                user = user,
                role = MemberRole.ADMIN,
                status = MemberStatus.ACTIVE
            )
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
            throw MemberNotFoundException(userId)
        }

        return group.toDetailDTO(activeMembers)
    }

    @Transactional
    fun updateGroupInfo(groupId: UUID, request: UpdateGroupRequest): GroupDetailDTO {
        val userId = userService.getAuthenticatedUserId()

        if (request.name == null && request.description == null && request.endDate == null) {
            return getGroup(groupId)
        }

        val group = groupRepository.findByIdWithCreatedBy(groupId) ?: throw GroupNotFoundException(groupId)
        validateAdminAccess(groupId, userId)
        validateGroupStatus(group.status, GroupStatus.ACTIVE)

        val beforeSnapshot = group.toSnapshot()

        request.name?.let { group.name = it.trim() }
        request.description?.let { group.description = it.trim() }
        request.endDate?.let { group.endDate = it }

        val updatedGroup = groupRepository.save(group)
        auditLog(group, AuditAction.GROUP_UPDATED, beforeSnapshot, updatedGroup.toSnapshot())

        return updatedGroup.toDetailDTO(getActiveGroupMembers(groupId))
    }

    @Transactional
    fun archiveGroup(groupId: UUID) {
        updateGroupStatus(groupId, GroupStatus.ACTIVE, GroupStatus.ARCHIVED, AuditAction.GROUP_ARCHIVED)
    }

    @Transactional
    fun reactivateGroup(groupId: UUID) {
        updateGroupStatus(groupId, GroupStatus.ARCHIVED, GroupStatus.ACTIVE, AuditAction.GROUP_REACTIVATED)
    }

    private fun updateGroupStatus(
        groupId: UUID,
        requiredStatus: GroupStatus,
        newStatus: GroupStatus,
        auditAction: AuditAction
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

    private fun getActiveGroupMembers(groupId: UUID): List<GroupMember> {
        return groupMemberRepository.findAllWithUserByGroupIdAndStatus(groupId, MemberStatus.ACTIVE)
    }

    private fun validateAdminAccess(groupId: UUID, userId: UUID) {
        val member = groupMemberRepository.findByGroupIdAndUserIdAndStatus(groupId, userId, MemberStatus.ACTIVE)
            ?: throw MemberNotFoundException(userId)

        if (member.role != MemberRole.ADMIN) {
            throw UnauthorizedException("Admin access required to modify group details.")
        }
    }

    private fun validateGroupStatus(currentStatus: GroupStatus, requiredStatus: GroupStatus) {
        if (currentStatus != requiredStatus) {
            throw BusinessRuleException("Group must be $requiredStatus to perform this action.")
        }
    }

    private fun auditLog(group: Group, action: AuditAction, before: Map<String, Any?>?, after: Map<String, Any?>?) {
        auditLogService.log(
            groupId = group.id,
            action = action,
            resourceType = AuditResourceType.GROUP,
            resourceId = group.id,
            beforeState = before,
            afterState = after
        )
    }

    private fun Group.toSnapshot(): Map<String, Any?> = mapOf(
        "id" to this.id,
        "name" to this.name,
        "description" to this.description,
        "currency" to this.currency,
        "status" to this.status.name,
        "endDate" to this.endDate?.toString()
    )
}
