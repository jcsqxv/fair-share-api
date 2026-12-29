package com.devspace.fairshareapi.notifications.dto

import com.devspace.fairshareapi.notifications.domain.Notification
import com.devspace.fairshareapi.notifications.domain.NotificationType
import com.devspace.fairshareapi.notifications.domain.ResourceType
import com.devspace.fairshareapi.notifications.service.NotificationMessage
import io.swagger.v3.oas.annotations.media.Schema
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
    @field:Schema(description = "Who it is about; null when it is about nobody in particular, such as a reminder.")
    val actor: NotificationActorDTO?,
)

data class NotificationActorDTO(
    val id: UUID,
    val displayName: String,
)

data class UnreadCountDTO(
    val count: Long,
)

data class MarkAllReadDTO(
    val updated: Int,
)

/** With the current [names] of the people it is about filled in. */
fun Notification.toDTO(names: Map<UUID, String>): NotificationDTO {
    val actorName = names[actorId]
    val shown = NotificationMessage(title, body, actorId, otherActorId).shownAs(actorName, names[otherActorId])
    return NotificationDTO(
        id = id,
        type = type,
        title = shown.title,
        body = shown.body,
        groupId = groupId,
        resourceType = resourceType,
        resourceId = resourceId,
        read = read,
        createdAt = requireNotNull(createdAt),
        readAt = readAt,
        actor = actorId?.let { id -> actorName?.let { NotificationActorDTO(id, it) } },
    )
}
