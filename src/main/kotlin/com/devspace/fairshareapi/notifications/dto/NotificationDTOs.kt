package com.devspace.fairshareapi.notifications.dto

import com.devspace.fairshareapi.notifications.domain.Notification
import com.devspace.fairshareapi.notifications.domain.NotificationType
import com.devspace.fairshareapi.notifications.domain.ResourceType
import java.time.Instant
import java.util.UUID

data class NotificationDTO(
    val id: UUID,
    val type: NotificationType,
    val title: String,
    val body: String?,
    val groupId: UUID?,
    val resourceType: ResourceType?,
    val resourceId: UUID?,
    val read: Boolean,
    val createdAt: Instant,
    val readAt: Instant?,
)

data class UnreadCountDTO(
    val count: Long,
)

data class MarkAllReadDTO(
    val updated: Int,
)

fun Notification.toDTO() =
    NotificationDTO(
        id = id,
        type = type,
        title = title,
        body = body,
        groupId = groupId,
        resourceType = resourceType,
        resourceId = resourceId,
        read = read,
        createdAt = requireNotNull(createdAt),
        readAt = readAt,
    )
