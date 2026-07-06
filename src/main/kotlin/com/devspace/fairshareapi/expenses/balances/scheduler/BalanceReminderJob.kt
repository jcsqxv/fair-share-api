package com.devspace.fairshareapi.expenses.balances.scheduler


import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

@Component
class BalanceReminderJob {
    private val logger = LoggerFactory.getLogger(this::class.java)

    @Scheduled(cron = $$"${app.scheduler.balance-reminder.cron}")
    @SchedulerLock(name = "balanceReminderJob", lockAtMostFor = "PT2H")
    fun sendBalanceReminders() {
        try {
            // TODO: Calculate balances
            // TODO: Send balance reminder
        } catch (ex: Exception) {
            logger.error("Balance Reminder Job Exception: ${ex.message}", ex)
        }
    }
}
