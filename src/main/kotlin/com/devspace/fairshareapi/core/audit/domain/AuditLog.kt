package com.devspace.fairshareapi.core.audit.domain

import com.devspace.fairshareapi.features.notifications.domain.ResourceType
import com.fasterxml.jackson.databind.JsonNode
import jakarta.persistence.*
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import org.springframework.data.annotation.CreatedDate
import org.springframework.data.jpa.domain.support.AuditingEntityListener
import java.time.Instant
import java.util.*

@Entity
@Table(name = "audit_logs")
@EntityListeners(AuditingEntityListener::class)
class AuditLog(
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(nullable = false, updatable = false)
    var id: UUID? = null,

    @CreatedDate
    @Column(nullable = false, updatable = false)
    var timestamp: Instant? = null,

    @Column(nullable = false, updatable = false)
    var actorId: UUID,

    @Column(updatable = false)
    var groupId: UUID? = null,

    @Column(nullable = false, updatable = false)
    @Enumerated(EnumType.STRING)
    var action: AuditAction,

    @Column(nullable = false, updatable = false)
    @Enumerated(EnumType.STRING)
    var resourceType: ResourceType,

    @Column(nullable = false, updatable = false)
    var resourceId: UUID,

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb", updatable = false)
    var before: JsonNode? = null,

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb", updatable = false)
    var after: JsonNode? = null,

    @Column(updatable = false)
    var ipAddress: String? = null

)
