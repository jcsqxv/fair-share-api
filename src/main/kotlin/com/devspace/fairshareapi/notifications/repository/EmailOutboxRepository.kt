package com.devspace.fairshareapi.notifications.repository

import com.devspace.fairshareapi.notifications.domain.EmailOutbox
import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

interface EmailOutboxRepository : JpaRepository<EmailOutbox, UUID>
