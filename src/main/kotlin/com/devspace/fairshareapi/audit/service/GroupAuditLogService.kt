package com.devspace.fairshareapi.audit.service

import com.devspace.fairshareapi.audit.domain.AuditAction
import com.devspace.fairshareapi.audit.domain.AuditLog
import com.devspace.fairshareapi.audit.domain.AuditResourceType
import com.devspace.fairshareapi.audit.dto.AuditLogDTO
import com.devspace.fairshareapi.audit.repository.AuditLogRepository
import com.devspace.fairshareapi.groups.domain.MemberRole
import com.devspace.fairshareapi.groups.service.GroupService
import com.devspace.fairshareapi.shared.PageableSanitizer
import com.devspace.fairshareapi.shared.SearchPattern
import com.devspace.fairshareapi.shared.exception.UnauthorizedException
import com.devspace.fairshareapi.shared.storage.ImageUrls
import com.devspace.fairshareapi.users.dto.UserSummaryDTO
import com.devspace.fairshareapi.users.repository.UserRepository
import com.devspace.fairshareapi.users.service.UserService
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * Reads a group's audit history. Kept apart from [AuditLogService], which [GroupService] uses to write
 * entries: reading needs [GroupService]'s check of the caller's role, and one service doing both would be a cycle.
 */
@Service
class GroupAuditLogService(
    private val auditLogRepository: AuditLogRepository,
    private val groupService: GroupService,
    private val userService: UserService,
    private val userRepository: UserRepository,
    private val imageUrls: ImageUrls,
) {
    /** A page of the group's entries, newest first unless sorted by `timestamp`: all of them for admins, and for other members none that only admins may see. */
    @Transactional(readOnly = true)
    fun getAuditLogs(
        groupId: UUID,
        resourceType: AuditResourceType?,
        actorId: UUID?,
        q: String?,
        pageable: Pageable,
    ): Page<AuditLogDTO> {
        val userId = userService.getAuthenticatedUserId()
        val role =
            groupService.internalGetActiveRole(groupId, userId)
                ?: throw UnauthorizedException("You are not an active member of this group.")
        val isAdmin = role == MemberRole.ADMIN
        val visible = AuditResourceType.entries.filter { isAdmin || !it.adminsOnly }

        val page =
            PageableSanitizer.sanitize(pageable, allowedSorts = SORTABLE, maxPageSize = MAX_PAGE_SIZE, tiebreakerColumn = "id")
        val entries = auditLogRepository.findForGroup(groupId, visible, isAdmin, resourceType, actorId, SearchPattern.containing(q), page)

        // Every actor on the page in one query
        val actors =
            userRepository
                .findAllById(entries.content.map { it.shownActorId(isAdmin) }.toSet())
                .associate { it.id to UserSummaryDTO(it, imageUrls.avatar(it)) }

        return entries.map {
            val actorId = it.shownActorId(isAdmin)
            AuditLogDTO(
                id = it.id,
                timestamp = it.timestamp,
                action = it.action,
                resourceType = it.resourceType,
                resourceId = it.resourceId,
                actor = actors[actorId] ?: UserSummaryDTO(id = actorId, displayName = DELETED_USER, avatarUrl = null),
                before = it.beforeState,
                after = it.afterState,
            )
        }
    }

    /** As the query filters and searches by: other members see whoever joined, not the admin who let them in. */
    private fun AuditLog.shownActorId(isAdmin: Boolean): UUID =
        if (!isAdmin && action == AuditAction.MEMBER_JOINED) {
            afterState?.get("userId")?.let { UUID.fromString(it.toString()) } ?: actorId
        } else {
            actorId
        }

    private companion object {
        const val MAX_PAGE_SIZE = 100
        const val DELETED_USER = "Deleted user"

        // Only the time can be sorted on; the entity property is also called timestamp
        val SORTABLE = mapOf("timestamp" to "timestamp")
    }
}
