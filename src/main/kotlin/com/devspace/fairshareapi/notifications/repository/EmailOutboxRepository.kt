package com.devspace.fairshareapi.notifications.repository

import com.devspace.fairshareapi.notifications.domain.EmailOutbox
import com.devspace.fairshareapi.notifications.domain.EmailStatus
import com.devspace.fairshareapi.notifications.domain.NotificationType
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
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

    /** The person's emails of this type to [recipient] that won't be sent before [until]. */
    @Query(
        """
        SELECT e FROM EmailOutbox e
        WHERE e.userId = :userId AND e.notificationType = :type AND e.recipient = :recipient
          AND e.status = :status AND e.nextAttemptAt > :until
        ORDER BY e.nextAttemptAt
    """,
    )
    fun findWaiting(
        @Param("userId") userId: UUID,
        @Param("type") type: NotificationType,
        @Param("recipient") recipient: String,
        @Param("until") until: Instant,
        @Param("status") status: EmailStatus = EmailStatus.PENDING,
    ): List<EmailOutbox>

    @Modifying
    @Query("UPDATE email_outbox SET body = :body WHERE id = :id", nativeQuery = true)
    fun replaceBody(
        @Param("id") id: UUID,
        @Param("body") body: String,
    ): Int
}
