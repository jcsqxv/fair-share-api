package com.devspace.fairshareapi.shared.idempotency

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** Deletes idempotency keys older than their time to live, hourly by default; one instance runs it at a time. */
@Component
class IdempotencyCleanupJob(
    private val idempotencyService: IdempotencyService,
) {
    private val logger = LoggerFactory.getLogger(this::class.java)

    @Scheduled(cron = $$"${app.scheduler.idempotency-cleanup.cron}")
    @SchedulerLock(name = "idempotencyCleanupJob", lockAtMostFor = "PT30M")
    fun deleteExpiredKeys() {
        try {
            val deleted = idempotencyService.deleteExpired()
            if (deleted > 0) logger.info("Deleted {} expired idempotency keys", deleted)
        } catch (ex: Exception) {
            logger.error("Idempotency key clean-up failed: {}", ex.message, ex)
        }
    }
}
