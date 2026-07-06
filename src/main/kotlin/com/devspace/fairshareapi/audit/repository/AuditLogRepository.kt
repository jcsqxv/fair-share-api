package com.devspace.fairshareapi.audit.repository

import com.devspace.fairshareapi.audit.domain.AuditLog
import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

interface AuditLogRepository : JpaRepository<AuditLog, UUID>
