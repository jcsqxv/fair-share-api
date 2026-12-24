package com.devspace.fairshareapi.notifications.controller

import com.devspace.fairshareapi.notifications.dto.MarkAllReadDTO
import com.devspace.fairshareapi.notifications.dto.NotificationDTO
import com.devspace.fairshareapi.notifications.dto.UnreadCountDTO
import com.devspace.fairshareapi.notifications.service.NotificationService
import org.springdoc.core.annotations.ParameterObject
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.web.PageableDefault
import org.springframework.web.bind.annotation.GetMapping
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
    @GetMapping
    fun getNotifications(
        @RequestParam(required = false) read: Boolean?,
        @RequestParam(required = false) groupId: UUID?,
        @ParameterObject @PageableDefault(size = 20) pageable: Pageable,
    ): Page<NotificationDTO> = notificationService.getNotifications(read, groupId, pageable)

    @GetMapping("/unread-count")
    fun getUnreadCount(): UnreadCountDTO = notificationService.getUnreadCount()

    @PatchMapping("/{notificationId}/read")
    fun markRead(
        @PathVariable notificationId: UUID,
    ): NotificationDTO = notificationService.markRead(notificationId)

    @PatchMapping("/read-all")
    fun markAllRead(
        @RequestParam(required = false) groupId: UUID?,
    ): MarkAllReadDTO = notificationService.markAllRead(groupId)
}
