package com.devspace.fairshareapi.expenses.balances.scheduler

import com.devspace.fairshareapi.expenses.balances.service.BalanceReminderService
import com.devspace.fairshareapi.expenses.balances.service.BalanceService
import com.devspace.fairshareapi.expenses.balances.service.ReminderGroup
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Instant
import java.util.UUID

/**
 * Reminds everyone who owes or is owed money in an active group (FS-049), weekly (Sunday 00:00 UTC by
 * default, BALANCE_REMINDER_CRON), at most once in 7 days per person and group. Groups are read a batch
 * at a time; each person is reminded in their own transaction, and one failure, of a person or a whole
 * group, never stops the rest.
 */
@Component
class BalanceReminderJob(
    private val reminders: BalanceReminderService,
    private val balanceService: BalanceService,
) {
    private val logger = LoggerFactory.getLogger(this::class.java)

    @Scheduled(cron = $$"${app.scheduler.balance-reminder.cron}")
    @SchedulerLock(name = "balanceReminderJob", lockAtMostFor = "PT2H")
    fun sendBalanceReminders() = run(Instant.now())

    fun run(
        now: Instant,
        batchSize: Int = BATCH_SIZE,
    ) {
        var after = UUID(0L, 0L)
        var sent = 0
        do {
            val batch = reminders.activeGroupsAfter(after, batchSize)
            batch.forEach { group ->
                try {
                    sent += remindGroup(group, now)
                } catch (ex: Exception) {
                    logger.error("Balance reminders for group {} failed: {}", group.id, ex.message, ex)
                }
            }
            after = batch.lastOrNull()?.id ?: after
        } while (batch.size == batchSize)
        logger.info("Sent {} balance reminders", sent)
    }

    private fun remindGroup(
        group: ReminderGroup,
        now: Instant,
    ): Int {
        val due = reminders.dueMembers(group.id, now)
        if (due.isEmpty()) return 0

        // One query for the whole group; former members' balances are left out by [due]
        val balances = balanceService.deriveBalances(group.id).filter { (userId, balance) -> balance != 0L && userId in due }
        return balances.count { (userId, balance) ->
            try {
                reminders.remind(group, userId, balance, now)
            } catch (ex: Exception) {
                logger.error("Balance reminder for {} in group {} failed: {}", userId, group.id, ex.message, ex)
                false
            }
        }
    }

    private companion object {
        const val BATCH_SIZE = 100
    }
}
