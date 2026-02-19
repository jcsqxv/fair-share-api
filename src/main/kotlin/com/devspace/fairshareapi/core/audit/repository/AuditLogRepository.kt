package com.devspace.fairshareapi.core.audit.repository

import com.devspace.fairshareapi.core.audit.domain.AuditLog
import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

interface AuditLogRepository : JpaRepository<AuditLog, UUID> {
}
