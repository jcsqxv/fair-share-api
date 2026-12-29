package com.devspace.fairshareapi.notifications.domain

import com.devspace.fairshareapi.shared.domain.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EntityListeners
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Table
import org.springframework.data.annotation.CreatedDate
import org.springframework.data.jpa.domain.support.AuditingEntityListener
import java.time.Instant
import java.util.UUID

@Entity
@Table(name = "notifications")
@EntityListeners(AuditingEntityListener::class)
class Notification(
    @Column(nullable = false)
    var userId: UUID,
    var groupId: UUID? = null,
    @Column(nullable = false)
    @Enumerated(EnumType.STRING)
    var type: NotificationType,
    /** With [ACTOR][com.devspace.fairshareapi.notifications.service.ACTOR] where [actorId]'s name goes. */
    @Column(nullable = false)
    var title: String,
    var body: String? = null,
    var actorId: UUID? = null,
    /** Whose name goes where the text holds [OTHER_ACTOR][com.devspace.fairshareapi.notifications.service.OTHER_ACTOR]. */
    var otherActorId: UUID? = null,
    @Enumerated(EnumType.STRING)
    var resourceType: ResourceType? = null,
    var resourceId: UUID? = null,
    @Column(nullable = false)
    var read: Boolean = false,
    @CreatedDate
    @Column(nullable = false, updatable = false)
    var createdAt: Instant? = null,
    var readAt: Instant? = null,
) : BaseEntity()
