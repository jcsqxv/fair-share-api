package com.devspace.fairshareapi.features.notifications.repository

import com.devspace.fairshareapi.features.notifications.domain.Notification
import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

interface NotificationRepository : JpaRepository<Notification, UUID> {
}
