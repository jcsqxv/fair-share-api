package com.devspace.fairshareapi.audit.service

import com.devspace.fairshareapi.audit.domain.AuditResourceType
import com.devspace.fairshareapi.audit.dto.AuditLogDTO
import com.devspace.fairshareapi.audit.repository.AuditLogRepository
import com.devspace.fairshareapi.groups.service.GroupService
import com.devspace.fairshareapi.shared.PageableSanitizer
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
 * entries: reading needs [GroupService]'s admin check, and one service doing both would be a cycle.
 */
@Service
class GroupAuditLogService(
    private val auditLogRepository: AuditLogRepository,
    private val groupService: GroupService,
    private val userService: UserService,
    private val userRepository: UserRepository,
    private val imageUrls: ImageUrls,
) {
    /** A page of the group's entries, newest first unless sorted by `timestamp`; admins only. */
    @Transactional(readOnly = true)
    fun getAuditLogs(
        groupId: UUID,
        resourceType: AuditResourceType?,
        pageable: Pageable,
    ): Page<AuditLogDTO> {
        val userId = userService.getAuthenticatedUserId()
        groupService.internalRequireAdmin(groupId, userId, "Admin access required to view the audit log.")

        val page =
            PageableSanitizer.sanitize(pageable, allowedSorts = SORTABLE, maxPageSize = MAX_PAGE_SIZE, tiebreakerColumn = "id")
        val entries =
            if (resourceType == null) {
                auditLogRepository.findAllByGroupId(groupId, page)
            } else {
                auditLogRepository.findAllByGroupIdAndResourceType(groupId, resourceType, page)
            }

        // Every actor on the page in one query
        val actors =
            userRepository
                .findAllById(entries.content.map { it.actorId }.toSet())
                .associate { it.id to UserSummaryDTO(it, imageUrls.avatar(it)) }

        return entries.map {
            AuditLogDTO(
                id = it.id,
                timestamp = it.timestamp,
                action = it.action,
                resourceType = it.resourceType,
                resourceId = it.resourceId,
                actor = actors[it.actorId] ?: UserSummaryDTO(id = it.actorId, displayName = DELETED_USER, avatarUrl = null),
                before = it.beforeState,
                after = it.afterState,
            )
        }
    }

    private companion object {
        const val MAX_PAGE_SIZE = 100
        const val DELETED_USER = "Deleted user"

        // Only the time can be sorted on; the entity property is also called timestamp
        val SORTABLE = mapOf("timestamp" to "timestamp")
    }
}
