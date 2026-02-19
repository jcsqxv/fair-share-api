package com.devspace.fairshareapi.features.notifications.domain

import jakarta.persistence.*
import org.springframework.data.annotation.CreatedDate
import org.springframework.data.jpa.domain.support.AuditingEntityListener
import java.time.Instant
import java.util.*

@Entity
@Table(name = "notifications")
@EntityListeners(AuditingEntityListener::class)
class Notification(
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(nullable = false, updatable = false)
    var id: UUID? = null,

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

    var readAt: Instant? = null

)
