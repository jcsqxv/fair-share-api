package com.devspace.fairshareapi.notifications.service

import com.devspace.fairshareapi.notifications.domain.EmailCategory
import com.devspace.fairshareapi.notifications.domain.EmailStatus
import com.devspace.fairshareapi.notifications.repository.EmailOutboxRepository
import com.devspace.fairshareapi.users.repository.UserRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** Sends the outbox's emails one at a time (FS-039), each in its own transaction. */
@Service
class EmailOutboxService(
    private val emailOutboxRepository: EmailOutboxRepository,
    private val userRepository: UserRepository,
    private val emailSender: EmailSender,
) {
    private val logger = LoggerFactory.getLogger(this::class.java)

    /**
     * Sends the email if it is still pending and due at [now], to the person's current address. A failed
     * send is tried again after 1, 2, 4, 8 and 16 minutes, then given up.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun send(
        id: UUID,
        now: Instant,
    ) {
        val email = emailOutboxRepository.findById(id).orElse(null) ?: return
        if (email.status != EmailStatus.PENDING || email.nextAttemptAt.isAfter(now)) return

        val user = userRepository.findById(email.userId).orElse(null)
        // Turned off since it was queued
        if (user != null && !EmailCategory.of(email.notificationType).isWantedBy(user)) {
            email.status = EmailStatus.SKIPPED
            emailOutboxRepository.save(email)
            return
        }

        email.attempts += 1
        try {
            val address = checkNotNull(user) { "User ${email.userId} not found" }.email
            emailSender.send(EmailMessage(to = address, subject = email.subject, body = email.body))
            email.status = EmailStatus.SENT
            email.sentAt = now
            email.lastError = null
        } catch (ex: Exception) {
            email.lastError = (ex.message ?: ex.javaClass.simpleName).take(MAX_ERROR_LENGTH)
            if (email.attempts >= MAX_ATTEMPTS) {
                email.status = EmailStatus.FAILED
                logger.error("Email {} given up after {} attempts: {}", id, email.attempts, email.lastError)
            } else {
                email.nextAttemptAt = now.plus(FIRST_RETRY.multipliedBy(1L shl (email.attempts - 1)))
                logger.warn("Email {} failed (attempt {}), retrying at {}: {}", id, email.attempts, email.nextAttemptAt, email.lastError)
            }
        }
        emailOutboxRepository.save(email)
    }

    private companion object {
        const val MAX_ATTEMPTS = 6
        const val MAX_ERROR_LENGTH = 500
        val FIRST_RETRY: Duration = Duration.ofMinutes(1)
    }
}
