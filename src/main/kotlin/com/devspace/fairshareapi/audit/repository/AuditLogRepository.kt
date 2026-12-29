package com.devspace.fairshareapi.audit.repository

import com.devspace.fairshareapi.audit.domain.AuditLog
import com.devspace.fairshareapi.audit.domain.AuditResourceType
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.util.UUID

/**
 * Whoever an entry is shown as done by. When an admin lets someone in they are the actor, which would tell other members
 * that there was a request to join, so for them it is the person who joined.
 */
private const val SHOWN_ACTOR =
    """
    CASE WHEN :forAdmin = FALSE AND a.action = 'MEMBER_JOINED'
         THEN COALESCE(CAST(FUNCTION('jsonb_extract_path_text', a.afterState, 'userId') AS uuid), a.actorId)
         ELSE a.actorId END
    """

/** Reads only: audit_logs is append-only and has no primary key (V8), so nothing here updates it. Only `AuditIpAddressJob` does. */
interface AuditLogRepository : JpaRepository<AuditLog, UUID> {
    /**
     * A page of the group's entries of the [visible] kinds; a null filter doesn't filter. [pattern] (see `SearchPattern`) is looked for in
     * the name of whoever did it, and in the title an expense had before or after.
     */
    @Query(
        """
        SELECT a FROM AuditLog a
        WHERE a.groupId = :groupId
          AND a.resourceType IN :visible
          AND (:resourceType IS NULL OR a.resourceType = :resourceType)
          AND (:actorId IS NULL OR $SHOWN_ACTOR = :actorId)
          AND (CAST(:pattern AS string) IS NULL
              OR LOWER(CAST(FUNCTION('jsonb_extract_path_text', a.beforeState, 'title') AS string)) LIKE LOWER(CAST(:pattern AS string)) ESCAPE '\'
              OR LOWER(CAST(FUNCTION('jsonb_extract_path_text', a.afterState, 'title') AS string)) LIKE LOWER(CAST(:pattern AS string)) ESCAPE '\'
              OR EXISTS (SELECT 1 FROM User u WHERE u.id = $SHOWN_ACTOR AND LOWER(u.displayName) LIKE LOWER(CAST(:pattern AS string)) ESCAPE '\'))
        """,
    )
    fun findForGroup(
        @Param("groupId") groupId: UUID,
        @Param("visible") visible: Collection<AuditResourceType>,
        @Param("forAdmin") forAdmin: Boolean,
        @Param("resourceType") resourceType: AuditResourceType?,
        @Param("actorId") actorId: UUID?,
        @Param("pattern") pattern: String?,
        pageable: Pageable,
    ): Page<AuditLog>
}
