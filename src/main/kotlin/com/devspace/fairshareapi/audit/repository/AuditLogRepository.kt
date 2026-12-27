package com.devspace.fairshareapi.audit.repository

import com.devspace.fairshareapi.audit.domain.AuditLog
import com.devspace.fairshareapi.audit.domain.AuditResourceType
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.util.UUID

/** Reads only: audit_logs is append-only and has no primary key (V8), so nothing here updates it. */
interface AuditLogRepository : JpaRepository<AuditLog, UUID> {
    /** A page of the group's entries; a null filter doesn't filter. */
    @Query(
        """
        SELECT a FROM AuditLog a
        WHERE a.groupId = :groupId
          AND (:resourceType IS NULL OR a.resourceType = :resourceType)
          AND (:actorId IS NULL OR a.actorId = :actorId)
        """,
    )
    fun findForGroup(
        @Param("groupId") groupId: UUID,
        @Param("resourceType") resourceType: AuditResourceType?,
        @Param("actorId") actorId: UUID?,
        pageable: Pageable,
    ): Page<AuditLog>
}
