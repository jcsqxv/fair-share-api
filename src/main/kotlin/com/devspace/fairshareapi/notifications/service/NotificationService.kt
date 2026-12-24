package com.devspace.fairshareapi.notifications.service

import com.devspace.fairshareapi.notifications.domain.Notification
import com.devspace.fairshareapi.notifications.domain.NotificationType
import com.devspace.fairshareapi.notifications.domain.ResourceType
import com.devspace.fairshareapi.notifications.repository.NotificationRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@Service
class NotificationService(
    private val notificationRepository: NotificationRepository,
) {
    private val logger = LoggerFactory.getLogger(this::class.java)

    /**
     * Tells [userIds] about a change, with [message], in the transaction that makes the change: if it
     * rolls back, nothing is sent. [inApp] saves one unread notification per person; [email] also emails
     * them.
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
            // Stub until the email outbox exists
            logger.info("Would email {} notification to {} people for resource {}", type, recipients.size, resourceId)
        }
    }
}
