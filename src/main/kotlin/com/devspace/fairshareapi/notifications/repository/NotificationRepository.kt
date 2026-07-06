package com.devspace.fairshareapi.notifications.repository

import com.devspace.fairshareapi.notifications.domain.Notification
import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

interface NotificationRepository : JpaRepository<Notification, UUID>
