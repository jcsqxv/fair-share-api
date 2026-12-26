package com.devspace.fairshareapi.shared.ratelimit

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** Removes shared rate limit buckets that are full again, every ten minutes by default; one instance at a time. */
@Component
class RateLimitCleanupJob(
    private val rateLimiter: RateLimiter,
) {
    private val logger = LoggerFactory.getLogger(this::class.java)

    @Scheduled(cron = $$"${app.scheduler.rate-limit-cleanup.cron}")
    @SchedulerLock(name = "rateLimitCleanupJob", lockAtMostFor = "PT10M")
    fun removeExpiredBuckets() {
        try {
            val removed = rateLimiter.removeExpired()
            if (removed > 0) logger.info("Removed {} rate limit buckets that were full again", removed)
        } catch (ex: Exception) {
            logger.error("Rate limit bucket clean-up failed: {}", ex.message, ex)
        }
    }
}
