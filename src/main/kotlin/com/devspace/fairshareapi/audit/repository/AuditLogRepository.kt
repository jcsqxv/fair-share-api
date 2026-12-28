package com.devspace.fairshareapi.audit.repository

import com.devspace.fairshareapi.audit.domain.AuditLog
import com.devspace.fairshareapi.audit.domain.AuditResourceType
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.util.UUID

/** Reads only: audit_logs is append-only and has no primary key (V8), so nothing here updates it. Only `AuditIpAddressJob` does. */
interface AuditLogRepository : JpaRepository<AuditLog, UUID> {
    /**
     * A page of the group's entries; a null filter doesn't filter. [pattern] (see `SearchPattern`) is looked for in
     * the name of whoever did it, and in the title an expense had before or after.
     */
    @Query(
        """
        SELECT a FROM AuditLog a
        WHERE a.groupId = :groupId
          AND (:resourceType IS NULL OR a.resourceType = :resourceType)
          AND (:actorId IS NULL OR a.actorId = :actorId)
          AND (CAST(:pattern AS string) IS NULL
              OR LOWER(CAST(FUNCTION('jsonb_extract_path_text', a.beforeState, 'title') AS string)) LIKE LOWER(CAST(:pattern AS string)) ESCAPE '\'
              OR LOWER(CAST(FUNCTION('jsonb_extract_path_text', a.afterState, 'title') AS string)) LIKE LOWER(CAST(:pattern AS string)) ESCAPE '\'
              OR EXISTS (SELECT 1 FROM User u WHERE u.id = a.actorId AND LOWER(u.displayName) LIKE LOWER(CAST(:pattern AS string)) ESCAPE '\'))
        """,
    )
    fun findForGroup(
        @Param("groupId") groupId: UUID,
        @Param("resourceType") resourceType: AuditResourceType?,
        @Param("actorId") actorId: UUID?,
        @Param("pattern") pattern: String?,
        pageable: Pageable,
    ): Page<AuditLog>
}
