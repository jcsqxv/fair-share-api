package com.devspace.fairshareapi.audit.repository

import com.devspace.fairshareapi.audit.domain.AuditLog
import com.devspace.fairshareapi.audit.domain.AuditResourceType
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

/** Reads only: audit_logs is append-only and has no primary key (V8), so nothing here updates it. */
interface AuditLogRepository : JpaRepository<AuditLog, UUID> {
    fun findAllByGroupId(
        groupId: UUID,
        pageable: Pageable,
    ): Page<AuditLog>

    fun findAllByGroupIdAndResourceType(
        groupId: UUID,
        resourceType: AuditResourceType,
        pageable: Pageable,
    ): Page<AuditLog>
}
