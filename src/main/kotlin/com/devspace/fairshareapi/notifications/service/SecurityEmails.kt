package com.devspace.fairshareapi.notifications.service

import com.devspace.fairshareapi.notifications.domain.EmailOutbox
import com.devspace.fairshareapi.notifications.domain.NotificationType
import com.devspace.fairshareapi.notifications.repository.EmailOutboxRepository
import com.devspace.fairshareapi.users.domain.User
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Duration
import java.time.Instant
import java.util.UUID

/**
 * Emails that tell someone their account was changed, in case it wasn't them. Nobody can turn them off. Each goes to
 * the address the person had at the time of the change: whoever took over the account may change that next.
 */
@Component
class SecurityEmails(
    private val emailOutboxRepository: EmailOutboxRepository,
) {
    /**
     * Says that [change] was made to where [user] gets paid. It waits [GATHERING], and the changes made meanwhile are
     * added to it. The caller holds the lock on the person's account, so two changes never both start an email.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun paymentDetailsChanged(
        user: User,
        change: String,
    ) {
        val now = Instant.now()
        val type = NotificationType.PAYMENT_DETAILS_CHANGED
        // Never one that is about to be sent: what is added while it is being sent would be lost
        val waiting = emailOutboxRepository.findWaiting(user.id, type, user.email, now.plus(TOO_LATE)).firstOrNull()
        if (waiting == null) {
            val message = NotificationTexts.paymentDetailsChanged(change)
            queue(user.id, type, message, user.email, now.plus(GATHERING))
            return
        }
        val changes = waiting.body.lines()
        val next = if (changes.size < MAX_CHANGES) change else NotificationTexts.MORE_CHANGES
        if (changes.last() != next) emailOutboxRepository.replaceBody(waiting.id, "${waiting.body}\n$next")
    }

    /** Tells [previousEmail] that the person no longer signs in with it. */
    @Transactional(propagation = Propagation.MANDATORY)
    fun emailChanged(
        userId: UUID,
        previousEmail: String,
    ) = queue(userId, NotificationType.EMAIL_CHANGED, NotificationTexts.emailChanged(), previousEmail, Instant.now())

    private fun queue(
        userId: UUID,
        type: NotificationType,
        message: NotificationMessage,
        recipient: String,
        sendAt: Instant,
    ) {
        emailOutboxRepository.save(
            EmailOutbox(
                userId = userId,
                notificationType = type,
                subject = message.title,
                body = message.body ?: message.title,
                groupId = null,
                resourceType = null,
                resourceId = null,
                recipient = recipient,
                nextAttemptAt = sendAt,
            ),
        )
    }

    private companion object {
        val GATHERING: Duration = Duration.ofMinutes(5)
        val TOO_LATE: Duration = Duration.ofSeconds(30)
        const val MAX_CHANGES = 10
    }
}
