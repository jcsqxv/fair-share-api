package com.devspace.fairshareapi.audit.dto

import com.devspace.fairshareapi.audit.domain.AuditAction
import com.devspace.fairshareapi.audit.domain.AuditResourceType
import com.devspace.fairshareapi.users.dto.UserSummaryDTO
import java.time.Instant
import java.util.UUID

/** One entry of a group's history; the IP address it was made from is never exposed. */
data class AuditLogDTO(
    val id: UUID,
    val timestamp: Instant,
    val action: AuditAction,
    val resourceType: AuditResourceType,
    val resourceId: UUID,
    val actor: UserSummaryDTO,
    val before: Map<String, Any>?,
    val after: Map<String, Any>?,
)
