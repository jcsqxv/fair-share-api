package com.devspace.fairshareapi.notifications.service

import com.devspace.fairshareapi.notifications.domain.Notification
import com.devspace.fairshareapi.notifications.domain.NotificationType
import com.devspace.fairshareapi.notifications.domain.ResourceType
import com.devspace.fairshareapi.notifications.repository.NotificationRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@Service
class NotificationService(
    private val notificationRepository: NotificationRepository,
) {
    private val logger = LoggerFactory.getLogger(this::class.java)

    @Transactional
    fun sendNotification(
        userId: UUID,
        type: NotificationType,
        resourceId: UUID,
        resourceType: ResourceType,
        inApp: Boolean = true,
        email: Boolean = false,
    ) {
        if (inApp) {
            val notification =
                Notification(
                    userId = userId,
                    type = type,
                    title = "New Notification",
                    resourceId = resourceId,
                    resourceType = resourceType,
                    read = false,
                )
            notificationRepository.save(notification)
            logger.info("Saved in-app notification of type $type for user $userId")
        }

        if (email) {
            // Stub for email sending logic
            logger.info("Sending email notification of type $type to user $userId for resource $resourceId")
        }
    }

    @Transactional
    fun sendBulkNotifications(
        userIds: List<UUID>,
        type: NotificationType,
        resourceId: UUID,
        resourceType: ResourceType,
        inApp: Boolean = true,
        email: Boolean = false,
    ) {
        if (inApp) {
            val notifications =
                userIds.map { userId ->
                    Notification(
                        userId = userId,
                        type = type,
                        title = "New Notification",
                        resourceId = resourceId,
                        resourceType = resourceType,
                        read = false,
                    )
                }
            notificationRepository.saveAll(notifications)
            logger.info("Saved ${notifications.size} in-app notifications of type $type for users $userIds")
        }

        if (email) {
            userIds.forEach { userId ->
                // Stub for email sending logic
                logger.info("Sending email notification of type $type to user $userId for resource $resourceId")
            }
        }
    }
}
