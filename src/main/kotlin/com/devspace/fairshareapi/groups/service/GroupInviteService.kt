package com.devspace.fairshareapi.groups.service

import com.devspace.fairshareapi.audit.domain.AuditAction
import com.devspace.fairshareapi.audit.domain.AuditResourceType
import com.devspace.fairshareapi.audit.service.AuditLogService
import com.devspace.fairshareapi.expenses.objections.service.ExpenseHoldService
import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.groups.domain.GroupInvite
import com.devspace.fairshareapi.groups.domain.GroupJoinRequest
import com.devspace.fairshareapi.groups.domain.GroupMember
import com.devspace.fairshareapi.groups.domain.InviteCodeDuration
import com.devspace.fairshareapi.groups.domain.JoinRequestStatus
import com.devspace.fairshareapi.groups.domain.MemberRole
import com.devspace.fairshareapi.groups.domain.MemberStatus
import com.devspace.fairshareapi.groups.dto.GroupDetailDTO
import com.devspace.fairshareapi.groups.dto.GroupInviteDTO
import com.devspace.fairshareapi.groups.dto.GroupInviteEntryDTO
import com.devspace.fairshareapi.groups.dto.InvitePreviewDTO
import com.devspace.fairshareapi.groups.dto.JoinRequestDTO
import com.devspace.fairshareapi.groups.dto.JoinResult
import com.devspace.fairshareapi.groups.dto.toDetailDTO
import com.devspace.fairshareapi.groups.repository.GroupInviteRepository
import com.devspace.fairshareapi.groups.repository.GroupJoinRequestRepository
import com.devspace.fairshareapi.groups.repository.GroupMemberRepository
import com.devspace.fairshareapi.notifications.domain.NotificationType
import com.devspace.fairshareapi.notifications.domain.ResourceType
import com.devspace.fairshareapi.notifications.service.NotificationService
import com.devspace.fairshareapi.notifications.service.NotificationTexts
import com.devspace.fairshareapi.shared.exception.InvalidInviteException
import com.devspace.fairshareapi.shared.exception.InviteNotFoundException
import com.devspace.fairshareapi.shared.exception.MemberAlreadyExistsException
import com.devspace.fairshareapi.shared.exception.UnauthorizedException
import com.devspace.fairshareapi.shared.storage.ImageUrls
import com.devspace.fairshareapi.users.domain.User
import com.devspace.fairshareapi.users.dto.UserSummaryDTO
import com.devspace.fairshareapi.users.service.UserService
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.security.SecureRandom
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Base64
import java.util.UUID

@Service
class GroupInviteService(
    private val groupInviteRepository: GroupInviteRepository,
    private val groupMemberRepository: GroupMemberRepository,
    private val auditLogService: AuditLogService,
    private val userService: UserService,
    private val imageUrls: ImageUrls,
    private val notificationService: NotificationService,
    private val joinRequestRepository: GroupJoinRequestRepository,
    private val groupService: GroupService,
    private val expenseHoldService: ExpenseHoldService,
    private val groupLimits: GroupLimits,
    @Value($$"${app.frontend.url:http://localhost:3000}") private val frontendUrl: String,
) {
    private val secureRandom = SecureRandom()

    @Transactional(readOnly = true)
    fun getInvites(groupId: UUID): GroupInviteDTO {
        val userId = userService.getAuthenticatedUserId()
        validateAdminAccess(groupId, userId)

        val liveInvites =
            groupInviteRepository.findAllByGroupIdAndActiveTrueAndExpiresAtAfter(groupId, Instant.now())
        return GroupInviteDTO(
            links = liveInvites.sortedBy { it.duration }.map { it.toEntryDTO() },
        )
    }

    @Transactional
    fun activate(
        groupId: UUID,
        duration: InviteCodeDuration,
    ): GroupInviteEntryDTO {
        val user = userService.getAuthenticatedUser()
        val now = Instant.now()

        validateAdminAccess(groupId, user.id)
        // Locked before the active invite is read, so two activations at once can't both create one
        val group = groupService.internalLockGroup(groupId)
        group.requireNotArchived()

        val existingInvite = groupInviteRepository.findByGroupIdAndDurationAndActiveTrue(groupId, duration)
        if (existingInvite != null) {
            // Return the existing invite while it's still usable
            if (existingInvite.expiresAt.isAfter(now)) {
                return existingInvite.toEntryDTO()
            }
            retireExpiredInvite(groupId, existingInvite)
        }

        val newInvite =
            GroupInvite(
                group = group,
                duration = duration,
                code = generateCode(),
                expiresAt = now.plus(duration.hours, ChronoUnit.HOURS),
                active = true,
                createdBy = user,
            )

        val savedInvite = groupInviteRepository.save(newInvite)

        auditLog(groupId, AuditAction.INVITE_CREATED, savedInvite.id, null, savedInvite.toSnapshot())

        return savedInvite.toEntryDTO()
    }

    @Transactional
    fun deactivate(
        groupId: UUID,
        duration: InviteCodeDuration,
    ): GroupInviteEntryDTO {
        val userId = userService.getAuthenticatedUserId()
        validateAdminAccess(groupId, userId)

        val invite =
            groupInviteRepository.findByGroupIdAndDurationAndActiveTrue(groupId, duration)
                ?: throw InviteNotFoundException("There is no active invite of this duration.")

        val beforeSnapshot = invite.toSnapshot()

        invite.active = false
        val updatedInvite = groupInviteRepository.save(invite)

        auditLog(groupId, AuditAction.INVITE_DEACTIVATED, invite.id, beforeSnapshot, updatedInvite.toSnapshot())

        return updatedInvite.toEntryDTO()
    }

    /** What an invite link is for, before using it. Refuses the links [join] refuses, and changes nothing. */
    @Transactional(readOnly = true)
    fun preview(code: String): InvitePreviewDTO {
        val userId = userService.getAuthenticatedUserId()
        val group = requireUsableInvite(code).group
        val membership = groupMemberRepository.findByGroupIdAndUserId(group.id, userId)

        return InvitePreviewDTO(
            groupName = group.name,
            memberCount = groupMemberRepository.countByGroupIdAndStatus(group.id, MemberStatus.ACTIVE),
            approvalRequired = needsApproval(group, membership),
            groupFull = groupLimits.isFull(group.id),
            groupId = group.id.takeIf { membership?.status == MemberStatus.ACTIVE },
            memberLimit = groupLimits.memberLimit,
        )
    }

    /**
     * Uses an invite link: joins at once, or, where an admin must approve, asks the group's
     * admins. Someone who was removed always needs approval; anyone else only if the group asks for it.
     */
    @Transactional
    fun join(code: String): JoinResult {
        // The person first, then the group, before anything of either is read (see GroupLimits)
        val user = userService.internalLockAuthenticatedUser()
        groupInviteRepository.findGroupIdByCode(code)?.let { groupService.internalLockGroup(it) }
        val invite = requireUsableInvite(code)

        val existingActiveMembers =
            groupMemberRepository.findAllWithUserByGroupIdAndStatus(
                invite.group.id,
                MemberStatus.ACTIVE,
            )

        if (existingActiveMembers.any { it.user.id == user.id }) {
            throw MemberAlreadyExistsException(user.id)
        }

        val formerMember = groupMemberRepository.findByGroupIdAndUserId(invite.group.id, user.id)
        if (needsApproval(invite.group, formerMember)) {
            return JoinResult.Requested(requestToJoin(invite, user, existingActiveMembers))
        }

        groupLimits.requireMayJoin(invite.group.id, user.id)
        val member = internalAdmit(invite.group, user, formerMember, existingActiveMembers)
        invite.useCount++
        groupInviteRepository.save(invite)

        // Read again: the answer has everyone, in the member list's order
        val members = groupMemberRepository.findAllWithUserByGroupIdSorted(invite.group.id)
        return JoinResult.Joined(invite.group.toDetailDTO(members, user.id, imageUrls, groupLimits.memberLimit))
    }

    /**
     * Makes [user] an active member, as an ordinary member, telling the members already there in the
     * app. Someone who left or was removed keeps their row, and (group_id, user_id) is unique, so it is
     * reused. Also used when an admin approves a join request: [approvedBy] isn't told of what they did.
     * The caller holds the group's lock and has checked the limits.
     */
    internal fun internalAdmit(
        group: Group,
        user: User,
        formerMember: GroupMember?,
        existingActiveMembers: List<GroupMember>,
        approvedBy: UUID? = null,
    ): GroupMember {
        val member =
            formerMember?.apply { rejoin() }
                ?: GroupMember(
                    group = group,
                    user = user,
                    role = MemberRole.MEMBER,
                    status = MemberStatus.ACTIVE,
                )
        if (formerMember != null) {
            groupMemberRepository.saveAndFlush(member)
            expenseHoldService.workOutAfterReturn(group.id, user.id)
        } else {
            groupMemberRepository.save(member)
        }

        auditLog(
            group.id,
            AuditAction.MEMBER_JOINED,
            member.id,
            null,
            mapOf("userId" to user.id, "role" to member.role.name),
            AuditResourceType.MEMBER,
        )
        notificationService.notify(
            userIds = existingActiveMembers.map { it.user.id } - setOfNotNull(approvedBy),
            type = NotificationType.MEMBER_JOINED,
            message = NotificationTexts.memberJoined(user.id, group.name),
            groupId = group.id,
            resourceType = ResourceType.MEMBER,
            resourceId = member.id,
        )
        return member
    }

    internal fun internalToRequestDTO(
        request: GroupJoinRequest,
        groupName: String,
        user: User,
    ) = JoinRequestDTO(
        id = request.id,
        groupId = request.groupId,
        groupName = groupName,
        user = UserSummaryDTO(user, imageUrls.avatar(user)),
        status = request.status,
        createdAt = request.createdAt,
        decidedAt = request.decidedAt,
    )

    /**
     * Asks the group's admins to let [user] in. Using the link again while a request is pending returns
     * that request and tells nobody again; the group's lock, which the caller holds, keeps two at once from both
     * being made. A new request is refused where approving it would be, so that none waits for nothing.
     */
    private fun requestToJoin(
        invite: GroupInvite,
        user: User,
        existingActiveMembers: List<GroupMember>,
    ): JoinRequestDTO {
        val group = invite.group
        joinRequestRepository.findByGroupIdAndUserIdAndStatus(group.id, user.id, JoinRequestStatus.PENDING)?.let {
            return internalToRequestDTO(it, group.name, user)
        }

        groupLimits.requireMayJoin(group.id, user.id)
        val request = joinRequestRepository.save(GroupJoinRequest(groupId = group.id, userId = user.id, inviteId = invite.id))
        invite.useCount++
        groupInviteRepository.save(invite)

        auditLog(
            group.id,
            AuditAction.JOIN_REQUESTED,
            request.id,
            null,
            mapOf("userId" to user.id, "inviteId" to invite.id),
            AuditResourceType.JOIN_REQUEST,
        )
        notificationService.notify(
            userIds = existingActiveMembers.filter { it.role == MemberRole.ADMIN }.map { it.user.id },
            type = NotificationType.JOIN_REQUESTED,
            message = NotificationTexts.joinRequested(user.id, group.name),
            groupId = group.id,
            resourceType = ResourceType.JOIN_REQUEST,
            resourceId = request.id,
        )
        return internalToRequestDTO(request, group.name, user)
    }

    // ─── Private Helpers ─────────────────────────────────────────────────────

    /** The live invite with this [code], for a group that is open. The errors never repeat the code. */
    private fun requireUsableInvite(code: String): GroupInvite {
        val invite = groupInviteRepository.findByCodeAndActiveTrue(code) ?: throw InviteNotFoundException()
        if (invite.expiresAt.isBefore(Instant.now())) throw InvalidInviteException("This invite link has expired.")
        invite.group.requireNotArchived()
        return invite
    }

    /** Whether an admin must let someone in: always after being removed, and otherwise if the group asks for it. */
    private fun needsApproval(
        group: Group,
        membership: GroupMember?,
    ) = group.joinApprovalRequired || membership?.status == MemberStatus.REMOVED

    private fun validateAdminAccess(
        groupId: UUID,
        userId: UUID,
    ) = groupService.internalRequireAdmin(groupId, userId, "Admin access required to manage invites.")

    /**
     * Deactivates an invite that is still flagged active but has expired.
     *
     * Flushes immediately: Hibernate orders INSERTs before UPDATEs at flush time, so without
     * this the replacement invite would violate `uq_group_invites_active_duration`.
     */
    private fun retireExpiredInvite(
        groupId: UUID,
        invite: GroupInvite,
    ) {
        val beforeSnapshot = invite.toSnapshot()

        invite.active = false
        val updatedInvite = groupInviteRepository.saveAndFlush(invite)

        auditLog(groupId, AuditAction.INVITE_DEACTIVATED, invite.id, beforeSnapshot, updatedInvite.toSnapshot())
    }

    private fun generateCode(): String {
        val bytes = ByteArray(16)
        secureRandom.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private fun auditLog(
        groupId: UUID,
        action: AuditAction,
        resourceId: UUID,
        before: Map<String, Any?>?,
        after: Map<String, Any?>?,
        resourceType: AuditResourceType = AuditResourceType.INVITE,
    ) {
        auditLogService.log(
            groupId = groupId,
            action = action,
            resourceType = resourceType,
            resourceId = resourceId,
            beforeState = before,
            afterState = after,
        )
    }

    private fun GroupInvite.toEntryDTO(): GroupInviteEntryDTO {
        val now = Instant.now()
        return GroupInviteEntryDTO(
            duration = this.duration,
            url = "$frontendUrl/join/${this.code}",
            expiresAt = this.expiresAt,
            useCount = this.useCount,
            active = this.active,
            effectivelyActive = this.active && this.expiresAt.isAfter(now),
            createdBy = UserSummaryDTO(this.createdBy, imageUrls.avatar(this.createdBy)),
            createdAt = this.createdAt,
        )
    }

    /**
     * Audit snapshot of an invite. Never includes `code`: it is a live bearer
     * secret, and anyone who reads the audit log could use it to join the group.
     * The invite `id` identifies it instead.
     */
    private fun GroupInvite.toSnapshot(): Map<String, Any?> =
        mapOf(
            "id" to this.id,
            "groupId" to this.group.id,
            "duration" to this.duration.name,
            "active" to this.active,
            "expiresAt" to this.expiresAt.toString(),
            "useCount" to this.useCount,
        )
}
