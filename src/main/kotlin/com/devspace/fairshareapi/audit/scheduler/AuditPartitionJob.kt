package com.devspace.fairshareapi.audit.scheduler

import com.devspace.fairshareapi.shared.logging.RequestReference
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.slf4j.LoggerFactory
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Instant
import java.time.ZoneOffset

/**
 * Keeps yearly audit_logs partitions for this year and the next two, so an audit insert, and
 * with it the action being audited, never fails for lack of one. Runs at startup and monthly (the 1st at
 * 03:00 UTC by default, AUDIT_PARTITIONS_CRON); a failure is logged as an error with a year or more to fix it.
 */
@Component
class AuditPartitionJob(
    private val jdbcTemplate: JdbcTemplate,
) {
    private val logger = LoggerFactory.getLogger(this::class.java)

    @EventListener(ApplicationReadyEvent::class)
    fun onStartup() = RequestReference.within { ensure() }

    @Scheduled(cron = $$"${app.scheduler.audit-partitions.cron}")
    @SchedulerLock(name = "auditPartitionJob", lockAtMostFor = "PT10M")
    fun scheduled() = ensure()

    /** Creates the missing partitions from [now]'s year (UTC) through two years ahead; returns how many. */
    fun run(now: Instant): Int {
        val year = now.atZone(ZoneOffset.UTC).year
        val created =
            jdbcTemplate.queryForObject("SELECT ensure_audit_partitions(?, ?)", Int::class.java, year, year + YEARS_AHEAD)!!
        if (created > 0) logger.info("Created {} audit log partition(s) up to {}", created, year + YEARS_AHEAD)
        return created
    }

    private fun ensure() {
        try {
            run(Instant.now())
        } catch (ex: Exception) {
            logger.error("Could not create audit log partitions; audit inserts fail once the last one ends", ex)
        }
    }

    private companion object {
        const val YEARS_AHEAD = 2
    }
}
