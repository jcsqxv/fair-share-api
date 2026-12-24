package com.devspace.fairshareapi.notifications.scheduler

import com.devspace.fairshareapi.notifications.repository.EmailOutboxRepository
import com.devspace.fairshareapi.notifications.service.EmailOutboxService
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.slf4j.LoggerFactory
import org.springframework.data.domain.PageRequest
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Instant

/**
 * Sends the emails waiting in the outbox (FS-039), every minute by default. Emails are written with the
 * change they report, so one saved just before the app stopped is sent on the next run. One email
 * failing never stops the others.
 */
@Component
class EmailOutboxJob(
    private val emailOutboxRepository: EmailOutboxRepository,
    private val emailOutboxService: EmailOutboxService,
) {
    private val logger = LoggerFactory.getLogger(this::class.java)

    @Scheduled(cron = $$"${app.scheduler.email-outbox.cron}")
    @SchedulerLock(name = "emailOutboxJob", lockAtMostFor = "PT10M")
    fun sendPendingEmails() = run(Instant.now())

    /** Sends every email due at [now], a batch at a time. */
    fun run(now: Instant) {
        repeat(MAX_BATCHES) {
            val due = emailOutboxRepository.findDueIds(now, PageRequest.of(0, BATCH_SIZE))
            due.forEach { id ->
                try {
                    emailOutboxService.send(id, now)
                } catch (ex: Exception) {
                    logger.error("Email {} will be tried again next run: {}", id, ex.message, ex)
                }
            }
            if (due.size < BATCH_SIZE) return
        }
    }

    private companion object {
        const val BATCH_SIZE = 100
        const val MAX_BATCHES = 10
    }
}
