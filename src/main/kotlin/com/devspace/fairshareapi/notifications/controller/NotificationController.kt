package com.devspace.fairshareapi.notifications.controller

import com.devspace.fairshareapi.notifications.domain.NotificationType
import com.devspace.fairshareapi.notifications.dto.MarkAllReadDTO
import com.devspace.fairshareapi.notifications.dto.NotificationDTO
import com.devspace.fairshareapi.notifications.dto.UnreadCountDTO
import com.devspace.fairshareapi.notifications.service.NotificationService
import com.devspace.fairshareapi.shared.SearchRequest
import io.swagger.v3.oas.annotations.Operation
import jakarta.validation.Valid
import org.springdoc.core.annotations.ParameterObject
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.web.PageableDefault
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** The logged-in person's own notifications. */
@RestController
@RequestMapping("/api/v1/notifications")
class NotificationController(
    private val notificationService: NotificationService,
) {
    @Operation(description = "The caller's notifications, newest first. `q` looks in the title and the body.")
    @GetMapping
    fun getNotifications(
        @RequestParam(required = false) read: Boolean?,
        @RequestParam(required = false) groupId: UUID?,
        @Valid @ParameterObject @ModelAttribute search: SearchRequest,
        @ParameterObject @PageableDefault(size = 20) pageable: Pageable,
    ): Page<NotificationDTO> = notificationService.getNotifications(read, groupId, search.q, pageable)

    @GetMapping("/unread-count")
    fun getUnreadCount(): UnreadCountDTO = notificationService.getUnreadCount()

    @PatchMapping("/{notificationId}/read")
    fun markRead(
        @PathVariable notificationId: UUID,
    ): NotificationDTO = notificationService.markRead(notificationId)

    @Operation(
        description =
            "Marks the caller's unread notifications read: all of them, or only one group's. Within a group, `resourceId` " +
                "(such as an expense or a payment, its comments included) and `type`, which can be repeated, narrow it down " +
                "together; without `groupId` they are refused with `GROUP_ID_REQUIRED`.",
    )
    @PatchMapping("/read-all")
    fun markAllRead(
        @RequestParam(required = false) groupId: UUID?,
        @RequestParam(required = false) resourceId: UUID?,
        @RequestParam(required = false) type: List<NotificationType>?,
    ): MarkAllReadDTO = notificationService.markAllRead(groupId, resourceId, type)
}
