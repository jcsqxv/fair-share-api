package com.devspace.fairshareapi.notifications.service

import com.devspace.fairshareapi.notifications.domain.EmailOutbox
import com.devspace.fairshareapi.notifications.domain.Notification
import com.devspace.fairshareapi.notifications.domain.NotificationType
import com.devspace.fairshareapi.notifications.domain.ResourceType
import com.devspace.fairshareapi.notifications.repository.EmailOutboxRepository
import com.devspace.fairshareapi.notifications.repository.NotificationRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@Service
class NotificationService(
    private val notificationRepository: NotificationRepository,
    private val emailOutboxRepository: EmailOutboxRepository,
) {
    /**
     * Tells [userIds] about a change, with [message], in the transaction that makes the change: if it
     * rolls back, nothing is sent. [inApp] saves one unread notification per person; [email] puts an
     * email to each in the outbox, which a job sends once this commits.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun notify(
        userIds: Collection<UUID>,
        type: NotificationType,
        message: NotificationMessage,
        groupId: UUID?,
        resourceType: ResourceType,
        resourceId: UUID,
        inApp: Boolean = true,
        email: Boolean = false,
    ) {
        val recipients = userIds.distinct()
        if (recipients.isEmpty()) return
        val text = message.fitted()

        if (inApp) {
            notificationRepository.saveAll(
                recipients.map { userId ->
                    Notification(
                        userId = userId,
                        groupId = groupId,
                        type = type,
                        title = text.title,
                        body = text.body,
                        resourceId = resourceId,
                        resourceType = resourceType,
                        read = false,
                    )
                },
            )
        }

        if (email) {
            emailOutboxRepository.saveAll(
                recipients.map { userId ->
                    EmailOutbox(
                        userId = userId,
                        notificationType = type,
                        subject = text.title,
                        body = text.body ?: text.title,
                        groupId = groupId,
                        resourceType = resourceType,
                        resourceId = resourceId,
                    )
                },
            )
        }
    }
}
