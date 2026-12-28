package com.devspace.fairshareapi.audit.scheduler

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.sql.Timestamp
import java.time.Duration
import java.time.Instant

/**
 * Removes the IP address from audit log entries older than 90 days (AUDIT_IP_ADDRESS_DAYS), daily at
 * 03:30 UTC by default (AUDIT_IP_ADDRESSES_CRON). The entries stay, and nothing else in them changes. Each
 * batch is a transaction of its own, so many old addresses never lock the audit log for long, and a failed run
 * keeps what it did; the next one goes on from there.
 */
@Component
class AuditIpAddressJob(
    private val jdbcTemplate: JdbcTemplate,
    @Value($$"${app.audit.ip-address-days}") private val days: Long,
) {
    private val logger = LoggerFactory.getLogger(this::class.java)

    init {
        require(days >= 1) { "app.audit.ip-address-days must be at least 1" }
    }

    @Scheduled(cron = $$"${app.scheduler.audit-ip-addresses.cron}")
    @SchedulerLock(name = "auditIpAddressJob", lockAtMostFor = "PT1H")
    fun removeOldAddresses() {
        try {
            run(Instant.now())
        } catch (ex: Exception) {
            logger.error("Removing old IP addresses from the audit log failed: {}", ex.message, ex)
        }
    }

    /** Removes the addresses of entries more than [days] days old at [now]; returns how many. */
    fun run(
        now: Instant,
        batchSize: Int = BATCH_SIZE,
    ): Int {
        val before = Timestamp.from(now.minus(Duration.ofDays(days)))
        var removed = 0
        do {
            // Outside a transaction, so each statement commits by itself
            val batch = jdbcTemplate.update(REMOVE_BATCH, before, batchSize)
            removed += batch
        } while (batch >= batchSize)
        if (removed > 0) logger.info("Removed {} IP addresses older than {} days from the audit log", removed, days)
        return removed
    }

    private companion object {
        const val BATCH_SIZE = 500

        // The table has no primary key; an entry's id and time together find it in its yearly partition
        val REMOVE_BATCH =
            """
            UPDATE audit_logs a
            SET ip_address = NULL
            FROM (SELECT id, "timestamp"
                  FROM audit_logs
                  WHERE ip_address IS NOT NULL AND "timestamp" < ?
                  ORDER BY "timestamp"
                  LIMIT ?) old
            WHERE a.id = old.id AND a."timestamp" = old."timestamp"
            """.trimIndent()
    }
}
