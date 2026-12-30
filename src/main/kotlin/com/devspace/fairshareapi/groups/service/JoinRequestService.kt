package com.devspace.fairshareapi.groups.service

import com.devspace.fairshareapi.audit.domain.AuditAction
import com.devspace.fairshareapi.audit.domain.AuditResourceType
import com.devspace.fairshareapi.audit.service.AuditLogService
import com.devspace.fairshareapi.groups.domain.GroupJoinRequest
import com.devspace.fairshareapi.groups.domain.JoinRequestStatus
import com.devspace.fairshareapi.groups.dto.JoinRequestDTO
import com.devspace.fairshareapi.groups.repository.GroupJoinRequestRepository
import com.devspace.fairshareapi.groups.repository.GroupMemberRepository
import com.devspace.fairshareapi.groups.repository.GroupRepository
import com.devspace.fairshareapi.notifications.domain.NotificationType
import com.devspace.fairshareapi.notifications.domain.ResourceType
import com.devspace.fairshareapi.notifications.service.NotificationService
import com.devspace.fairshareapi.notifications.service.NotificationTexts
import com.devspace.fairshareapi.shared.exception.GroupNotFoundException
import com.devspace.fairshareapi.shared.exception.InvalidStateTransitionException
import com.devspace.fairshareapi.shared.exception.JoinRequestNotFoundException
import com.devspace.fairshareapi.shared.exception.MemberAlreadyExistsException
import com.devspace.fairshareapi.shared.exception.UserNotFoundException
import com.devspace.fairshareapi.users.repository.UserRepository
import com.devspace.fairshareapi.users.service.UserService
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** Admins deciding who may join a group that asks for approval, or who was removed; and people withdrawing their own requests. */
@Service
class JoinRequestService(
    private val joinRequestRepository: GroupJoinRequestRepository,
    private val groupService: GroupService,
    private val groupInviteService: GroupInviteService,
    private val groupRepository: GroupRepository,
    private val groupMemberRepository: GroupMemberRepository,
    private val userService: UserService,
    private val userRepository: UserRepository,
    private val auditLogService: AuditLogService,
    private val notificationService: NotificationService,
    private val groupLimits: GroupLimits,
) {
    /** The group's pending requests, newest first; for its active admins. */
    @Transactional(readOnly = true)
    fun getPending(groupId: UUID): List<JoinRequestDTO> {
        requireAdmin(groupId)
        val groupName = groupRepository.findNameById(groupId) ?: throw GroupNotFoundException(groupId)
        val requests = joinRequestRepository.findAllByGroupIdAndStatusOrderByCreatedAtDesc(groupId, JoinRequestStatus.PENDING)
        // Every requester in one query
        val users = userRepository.findAllById(requests.map { it.userId }).associateBy { it.id }
        return requests.mapNotNull { request ->
            users[request.userId]?.let { groupInviteService.internalToRequestDTO(request, groupName, it) }
        }
    }

    /** Lets the person in, as an ordinary member, and tells them by email; not while the group is archived. */
    @Transactional
    fun approve(
        groupId: UUID,
        requestId: UUID,
    ): JoinRequestDTO {
        val adminId = requireAdmin(groupId)
        // The person first, then the group (see GroupLimits)
        val requesterId = joinRequestRepository.findUserId(requestId, groupId) ?: throw JoinRequestNotFoundException(requestId)
        userService.internalLockAccount(requesterId)
        val group = groupService.internalLockGroup(groupId)
        val request = pendingRequest(groupId, requestId)
        group.requireNotArchived()

        val user = userRepository.findById(request.userId).orElseThrow { UserNotFoundException(request.userId) }
        val activeMembers = groupService.internalGetActiveGroupMembers(groupId)
        if (activeMembers.any { it.user.id == user.id }) throw MemberAlreadyExistsException(user.id)

        groupLimits.requireMayApprove(groupId, user.id, user.displayName)
        groupInviteService.internalAdmit(
            group,
            user,
            groupMemberRepository.findByGroupIdAndUserId(groupId, user.id),
            activeMembers,
            approvedBy = adminId,
        )
        decide(request, JoinRequestStatus.APPROVED, adminId, AuditAction.JOIN_REQUEST_APPROVED)
        notificationService.notify(
            userIds = listOf(user.id),
            type = NotificationType.JOIN_APPROVED,
            message = NotificationTexts.joinApproved(group.name),
            groupId = groupId,
            resourceType = ResourceType.JOIN_REQUEST,
            resourceId = request.id,
        )
        return groupInviteService.internalToRequestDTO(request, group.name, user)
    }

    /** Turns the person away and tells them by email; they may ask again. */
    @Transactional
    fun reject(
        groupId: UUID,
        requestId: UUID,
    ): JoinRequestDTO {
        val adminId = requireAdmin(groupId)
        val group = groupService.internalLockGroup(groupId)
        val request = pendingRequest(groupId, requestId)
        val user = userRepository.findById(request.userId).orElseThrow { UserNotFoundException(request.userId) }

        decide(request, JoinRequestStatus.REJECTED, adminId, AuditAction.JOIN_REQUEST_REJECTED)
        notificationService.notify(
            userIds = listOf(user.id),
            type = NotificationType.JOIN_REJECTED,
            message = NotificationTexts.joinRejected(group.name),
            groupId = groupId,
            resourceType = ResourceType.JOIN_REQUEST,
            resourceId = request.id,
        )
        return groupInviteService.internalToRequestDTO(request, group.name, user)
    }

    /** The caller's own requests to join, in any group and of any status, newest first. */
    @Transactional(readOnly = true)
    fun getMine(): List<JoinRequestDTO> {
        val user = userService.getAuthenticatedUser()
        val requests = joinRequestRepository.findAllByUserIdOrderByCreatedAtDesc(user.id)
        // Every group's name in one query
        val names = groupRepository.findAllById(requests.map { it.groupId }.toSet()).associate { it.id to it.name }
        return requests.mapNotNull { request ->
            names[request.groupId]?.let { groupInviteService.internalToRequestDTO(request, it, user) }
        }
    }

    /**
     * Withdraws one of the caller's requests while it is still pending. Someone else's request is
     * not found, so nobody learns of it. The group's lock keeps an admin from deciding it at the same time.
     */
    @Transactional
    fun cancelMine(requestId: UUID): JoinRequestDTO {
        val user = userService.getAuthenticatedUser()
        val groupId = joinRequestRepository.findByIdAndUserId(requestId, user.id)?.groupId ?: throw JoinRequestNotFoundException(requestId)
        val group = groupService.internalLockGroup(groupId)
        val request = pendingRequest(groupId, requestId)

        decide(request, JoinRequestStatus.CANCELLED, user.id, AuditAction.JOIN_REQUEST_CANCELLED)
        return groupInviteService.internalToRequestDTO(request, group.name, user)
    }

    private fun requireAdmin(groupId: UUID): UUID {
        val userId = userService.getAuthenticatedUserId()
        groupService.internalRequireAdmin(groupId, userId, "Admin access required to manage join requests.")
        return userId
    }

    // Read after the group's lock, so two admins deciding at once can't both act on it
    private fun pendingRequest(
        groupId: UUID,
        requestId: UUID,
    ): GroupJoinRequest {
        val request = joinRequestRepository.findByIdAndGroupId(requestId, groupId) ?: throw JoinRequestNotFoundException(requestId)
        if (request.status != JoinRequestStatus.PENDING) {
            throw InvalidStateTransitionException("This join request was already ${request.status.name.lowercase()}.")
        }
        return request
    }

    private fun decide(
        request: GroupJoinRequest,
        decision: JoinRequestStatus,
        decidedBy: UUID,
        action: AuditAction,
    ) {
        request.decide(decision, decidedBy)
        joinRequestRepository.save(request)
        // No admin has to look at it any more
        notificationService.markReadForEveryone(NotificationType.JOIN_REQUESTED, request.id)
        auditLogService.log(
            groupId = request.groupId,
            action = action,
            resourceType = AuditResourceType.JOIN_REQUEST,
            resourceId = request.id,
            beforeState = mapOf("status" to JoinRequestStatus.PENDING.name),
            afterState = mapOf("status" to decision.name, "userId" to request.userId, "decidedAt" to request.decidedAt.toString()),
        )
    }
}
