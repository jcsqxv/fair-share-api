package com.devspace.fairshareapi.notifications.domain

import com.devspace.fairshareapi.shared.UUIDv7
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EntityListeners
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.springframework.data.annotation.CreatedDate
import org.springframework.data.jpa.domain.support.AuditingEntityListener
import java.time.Instant
import java.util.UUID

@Entity
@Table(name = "notifications")
@EntityListeners(AuditingEntityListener::class)
class Notification(
    @Id
    @Column(nullable = false, updatable = false)
    var id: UUID = UUIDv7.randomUUID(),
    @Column(nullable = false)
    var userId: UUID,
    var groupId: UUID? = null,
    @Column(nullable = false)
    @Enumerated(EnumType.STRING)
    var type: NotificationType,
    @Column(nullable = false)
    var title: String,
    var body: String? = null,
    @Enumerated(EnumType.STRING)
    var resourceType: ResourceType? = null,
    var resourceId: UUID? = null,
    @Column(nullable = false)
    var read: Boolean = false,
    @CreatedDate
    @Column(nullable = false, updatable = false)
    var createdAt: Instant? = null,
    var readAt: Instant? = null,
)
