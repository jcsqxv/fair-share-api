package com.devspace.fairshareapi.notifications.repository

import com.devspace.fairshareapi.notifications.domain.EmailOutbox
import com.devspace.fairshareapi.notifications.domain.EmailStatus
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant
import java.util.UUID

interface EmailOutboxRepository : JpaRepository<EmailOutbox, UUID> {
    /** Pending emails due at [now], oldest first. */
    @Query(
        "SELECT e.id FROM EmailOutbox e WHERE e.status = :status AND e.nextAttemptAt <= :now ORDER BY e.nextAttemptAt, e.id",
    )
    fun findDueIds(
        @Param("now") now: Instant,
        pageable: Pageable,
        @Param("status") status: EmailStatus = EmailStatus.PENDING,
    ): List<UUID>
}
