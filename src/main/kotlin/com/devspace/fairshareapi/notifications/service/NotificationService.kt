package com.devspace.fairshareapi.notifications.service

import com.devspace.fairshareapi.notifications.domain.EmailCategory
import com.devspace.fairshareapi.notifications.domain.EmailOutbox
import com.devspace.fairshareapi.notifications.domain.Notification
import com.devspace.fairshareapi.notifications.domain.NotificationType
import com.devspace.fairshareapi.notifications.domain.ResourceType
import com.devspace.fairshareapi.notifications.dto.MarkAllReadDTO
import com.devspace.fairshareapi.notifications.dto.NotificationDTO
import com.devspace.fairshareapi.notifications.dto.UnreadCountDTO
import com.devspace.fairshareapi.notifications.dto.toDTO
import com.devspace.fairshareapi.notifications.repository.EmailOutboxRepository
import com.devspace.fairshareapi.notifications.repository.NotificationRepository
import com.devspace.fairshareapi.shared.SearchPattern
import com.devspace.fairshareapi.shared.exception.BadRequestException
import com.devspace.fairshareapi.shared.exception.NotificationNotFoundException
import com.devspace.fairshareapi.users.repository.UserRepository
import com.devspace.fairshareapi.users.service.UserService
import org.springframework.data.domain.Page
import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.Pageable
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.util.UUID

@Service
class NotificationService(
    private val notificationRepository: NotificationRepository,
    private val emailOutboxRepository: EmailOutboxRepository,
    private val userService: UserService,
    private val userRepository: UserRepository,
) {
    /**
     * Tells [userIds] about a change, with [message], in the transaction that makes the change: if it
     * rolls back, nothing is sent. The [type] decides the channels: in the app, one unread
     * notification per person; by email, one email each in the outbox, which a job sends once this
     * commits, except to people who turned that kind of email off.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun notify(
        userIds: Collection<UUID>,
        type: NotificationType,
        message: NotificationMessage,
        groupId: UUID?,
        resourceType: ResourceType,
        resourceId: UUID,
    ) {
        val recipients = userIds.distinct()
        if (recipients.isEmpty()) return
        val text = message.fitted()

        if (type.inApp) {
            notificationRepository.saveAll(
                recipients.map { userId ->
                    Notification(
                        userId = userId,
                        groupId = groupId,
                        type = type,
                        title = text.title,
                        body = text.body,
                        actorId = text.actorId,
                        resourceId = resourceId,
                        resourceType = resourceType,
                        read = false,
                    )
                },
            )
        }

        if (type.email) {
            val category = EmailCategory.of(type)
            val wanted = userRepository.findAllById(recipients).filter { category == null || category.isWantedBy(it) }.map { it.id }
            emailOutboxRepository.saveAll(
                wanted.map { userId ->
                    EmailOutbox(
                        userId = userId,
                        notificationType = type,
                        subject = text.title,
                        body = text.body ?: text.title,
                        actorId = text.actorId,
                        groupId = groupId,
                        resourceType = resourceType,
                        resourceId = resourceId,
                    )
                },
            )
        }
    }

    /**
     * A page of the caller's notifications, newest first, optionally only [read] or unread ones, only one group's, and
     * only those that say [q].
     */
    @Transactional(readOnly = true)
    fun getNotifications(
        read: Boolean?,
        groupId: UUID?,
        q: String?,
        pageable: Pageable,
    ): Page<NotificationDTO> {
        val userId = userService.getAuthenticatedUserId()
        if (pageable.sort.isSorted) {
            throw BadRequestException("INVALID_SORT", "Notifications are always listed newest first, so sort is not supported.")
        }
        val page = PageRequest.of(pageable.pageNumber, minOf(pageable.pageSize, MAX_PAGE_SIZE))
        val pattern = SearchPattern.containing(q)
        val notifications = notificationRepository.findForUser(userId, read, groupId, pattern, ACTOR, OTHER_ACTOR, UNKNOWN_ACTOR, page)
        val names = actorNames(notifications.content)
        return notifications.map { it.toDTO(names) }
    }

    @Transactional(readOnly = true)
    fun getUnreadCount(): UnreadCountDTO =
        UnreadCountDTO(notificationRepository.countByUserIdAndReadFalse(userService.getAuthenticatedUserId()))

    /**
     * Marks one of the caller's notifications read; marking it again keeps the time it was first read. When another
     * comment changes it at the same moment, it stays unread and is returned with that comment.
     */
    @Transactional
    fun markRead(notificationId: UUID): NotificationDTO {
        val userId = userService.getAuthenticatedUserId()

        // Someone else's notification is not found, so its existence is not revealed
        fun find() = notificationRepository.findByIdAndUserId(notificationId, userId) ?: throw NotificationNotFoundException(notificationId)
        var notification = find()
        if (!notification.read) {
            notificationRepository.markRead(notificationId, requireNotNull(notification.createdAt), Instant.now())
            notification = find()
        }
        return notification.toDTO(actorNames(listOf(notification)))
    }

    /**
     * Marks all the caller's unread notifications read, or only one group's, in one update; within the group, also only
     * those about [resourceId] or of one of [types]. Whether the group exists isn't checked, nor told.
     */
    @Transactional
    fun markAllRead(
        groupId: UUID?,
        resourceId: UUID?,
        types: Collection<NotificationType>?,
    ): MarkAllReadDTO {
        val userId = userService.getAuthenticatedUserId()
        if (groupId == null && (resourceId != null || types != null)) {
            throw BadRequestException("GROUP_ID_REQUIRED", "resourceId and type can only be used together with groupId.")
        }
        val typeNames = types?.map { it.name }?.toTypedArray()
        return MarkAllReadDTO(notificationRepository.markAllRead(userId, groupId, resourceId, typeNames, Instant.now()))
    }

    /**
     * Marks everyone's notifications of this [type] about [resourceId] read, once there is nothing left to do about it,
     * in the transaction that settles it.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun markReadForEveryone(
        type: NotificationType,
        resourceId: UUID,
    ) {
        notificationRepository.markReadForEveryone(type, resourceId, Instant.now())
    }

    /** The current names of the people [notifications] name, in one query. */
    private fun actorNames(notifications: List<Notification>): Map<UUID, String> {
        val ids = notifications.flatMap { listOfNotNull(it.actorId, it.otherActorId) }.toSet()
        if (ids.isEmpty()) return emptyMap()
        return userRepository.findAllById(ids).associate { it.id to it.displayName }
    }

    private companion object {
        const val MAX_PAGE_SIZE = 50
    }
}
