package com.devspace.fairshareapi.audit.domain

import com.devspace.fairshareapi.shared.UUIDv7
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import java.time.Instant
import java.util.UUID

@Entity
@Table(name = "audit_logs")
class AuditLog(
    @Id
    @Column(nullable = false, updatable = false)
    val id: UUID = UUIDv7.randomUUID(),
    @Column(nullable = false, updatable = false)
    val timestamp: Instant = Instant.now(),
    @Column(nullable = false, updatable = false)
    val actorId: UUID,
    @Column(updatable = false)
    val groupId: UUID?,
    @Column(nullable = false, length = 255, updatable = false)
    @Enumerated(EnumType.STRING)
    val action: AuditAction,
    @Column(nullable = false, length = 255, updatable = false)
    @Enumerated(EnumType.STRING)
    val resourceType: AuditResourceType,
    @Column(nullable = false, updatable = false)
    val resourceId: UUID,
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "before", columnDefinition = "jsonb", updatable = false)
    val beforeState: Map<String, Any>?,
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "after", columnDefinition = "jsonb", updatable = false)
    val afterState: Map<String, Any>?,
    @Column(length = 255, updatable = false)
    val ipAddress: String?,
)
