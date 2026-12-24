package com.devspace.fairshareapi.groups.service

import com.devspace.fairshareapi.audit.domain.AuditAction
import com.devspace.fairshareapi.audit.domain.AuditResourceType
import com.devspace.fairshareapi.audit.service.AuditLogService
import com.devspace.fairshareapi.groups.domain.GroupInvite
import com.devspace.fairshareapi.groups.domain.GroupMember
import com.devspace.fairshareapi.groups.domain.InviteCodeDuration
import com.devspace.fairshareapi.groups.domain.MemberRole
import com.devspace.fairshareapi.groups.domain.MemberStatus
import com.devspace.fairshareapi.groups.dto.GroupDetailDTO
import com.devspace.fairshareapi.groups.dto.GroupInviteDTO
import com.devspace.fairshareapi.groups.dto.GroupInviteEntryDTO
import com.devspace.fairshareapi.groups.dto.toDetailDTO
import com.devspace.fairshareapi.groups.repository.GroupInviteRepository
import com.devspace.fairshareapi.groups.repository.GroupMemberRepository
import com.devspace.fairshareapi.groups.repository.GroupRepository
import com.devspace.fairshareapi.notifications.domain.NotificationType
import com.devspace.fairshareapi.notifications.domain.ResourceType
import com.devspace.fairshareapi.notifications.service.NotificationService
import com.devspace.fairshareapi.notifications.service.NotificationTexts
import com.devspace.fairshareapi.shared.exception.GroupNotFoundException
import com.devspace.fairshareapi.shared.exception.InvalidInviteException
import com.devspace.fairshareapi.shared.exception.InviteNotFoundException
import com.devspace.fairshareapi.shared.exception.MemberAlreadyExistsException
import com.devspace.fairshareapi.shared.exception.UnauthorizedException
import com.devspace.fairshareapi.shared.storage.ImageUrls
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
    private val groupRepository: GroupRepository,
    private val auditLogService: AuditLogService,
    private val userService: UserService,
    private val imageUrls: ImageUrls,
    private val notificationService: NotificationService,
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
        val group = groupRepository.findById(groupId).orElseThrow { GroupNotFoundException(groupId) }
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
                ?: throw InviteNotFoundException(groupId.toString())

        val beforeSnapshot = invite.toSnapshot()

        invite.active = false
        val updatedInvite = groupInviteRepository.save(invite)

        auditLog(groupId, AuditAction.INVITE_DEACTIVATED, invite.id, beforeSnapshot, updatedInvite.toSnapshot())

        return updatedInvite.toEntryDTO()
    }

    @Transactional
    fun join(code: String): GroupDetailDTO {
        val user = userService.getAuthenticatedUser()
        val now = Instant.now()

        val invite =
            groupInviteRepository.findByCodeAndActiveTrue(code)
                ?: throw InviteNotFoundException(code)

        if (invite.expiresAt.isBefore(now)) {
            throw InvalidInviteException("Invite code '$code' has expired.")
        }

        invite.group.requireNotArchived()

        val existingActiveMembers =
            groupMemberRepository.findAllWithUserByGroupIdAndStatus(
                invite.group.id,
                MemberStatus.ACTIVE,
            )

        if (existingActiveMembers.any { it.user.id == user.id }) {
            throw MemberAlreadyExistsException(user.id)
        }

        val formerMember = groupMemberRepository.findByGroupIdAndUserId(invite.group.id, user.id)
        if (formerMember?.status == MemberStatus.REMOVED) {
            throw UnauthorizedException("You were removed from this group and cannot rejoin it.")
        }

        // Someone who left keeps their row, and (group_id, user_id) is unique, so reuse it
        val member =
            formerMember?.apply { rejoin() }
                ?: GroupMember(
                    group = invite.group,
                    user = user,
                    role = MemberRole.MEMBER,
                    status = MemberStatus.ACTIVE,
                )
        groupMemberRepository.save(member)

        invite.useCount++
        groupInviteRepository.save(invite)

        auditLog(
            invite.group.id,
            AuditAction.MEMBER_JOINED,
            member.id,
            null,
            mapOf("userId" to user.id, "role" to member.role.name),
        )
        // In the app only: joining is too common to email about
        notificationService.notify(
            userIds = existingActiveMembers.map { it.user.id },
            type = NotificationType.MEMBER_JOINED,
            message = NotificationTexts.memberJoined(user.displayName, invite.group.name),
            groupId = invite.group.id,
            resourceType = ResourceType.MEMBER,
            resourceId = member.id,
        )

        return invite.group.toDetailDTO(existingActiveMembers + member, imageUrls)
    }

    // ─── Private Helpers ─────────────────────────────────────────────────────

    private fun validateAdminAccess(
        groupId: UUID,
        userId: UUID,
    ) {
        val member =
            groupMemberRepository.findByGroupIdAndUserIdAndStatus(groupId, userId, MemberStatus.ACTIVE)
                ?: throw UnauthorizedException("You are not a member of this group.")

        if (member.role != MemberRole.ADMIN) {
            throw UnauthorizedException("Admin access required to manage invites.")
        }
    }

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
    ) {
        auditLogService.log(
            groupId = groupId,
            action = action,
            resourceType = AuditResourceType.INVITE,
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
