package com.devspace.fairshareapi.expenses.recurring.scheduler

import com.devspace.fairshareapi.expenses.recurring.repository.RecurringExpenseRepository
import com.devspace.fairshareapi.expenses.recurring.service.RecurringExpenseBlockedException
import com.devspace.fairshareapi.expenses.recurring.service.RecurringOccurrenceService
import com.devspace.fairshareapi.shared.exception.BadRequestException
import com.devspace.fairshareapi.shared.exception.UnauthorizedException
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

/**
 * Creates the expenses that recurring expenses fall due for, daily at 02:00 UTC by default.
 * Each due template is caught up to today, one expense per transaction. One that can't go on (someone
 * on it has left, the group is archived) is paused and its creator told; a failure that may pass, such
 * as exchange rates being unavailable, leaves it due for the next run. One template's failure never
 * stops another's.
 */
@Component
class RecurringExpenseJob(
    private val recurringExpenseRepository: RecurringExpenseRepository,
    private val occurrences: RecurringOccurrenceService,
) {
    private val logger = LoggerFactory.getLogger(this::class.java)

    @Scheduled(cron = $$"${app.scheduler.recurring-expenses.cron}")
    @SchedulerLock(name = "recurringExpenseJob", lockAtMostFor = "PT1H")
    fun createDueExpenses() = run(LocalDate.now(ZoneOffset.UTC))

    /** Creates every expense due on or before [today]. */
    fun run(today: LocalDate) {
        recurringExpenseRepository.findDueIds(today).forEach { id ->
            try {
                catchUp(id, today)
            } catch (ex: Exception) {
                logger.error("Recurring expense {} will be tried again next run: {}", id, ex.message, ex)
            }
        }
    }

    private fun catchUp(
        id: UUID,
        today: LocalDate,
    ) {
        repeat(MAX_PERIODS_PER_RUN) {
            val created =
                try {
                    occurrences.createNext(id, today)
                } catch (ex: RecurringExpenseBlockedException) {
                    logger.info("Recurring expense {} paused: {}", id, ex.message)
                    occurrences.pause(id, ex.reason, ex.membersLeft)
                    return
                } catch (ex: RuntimeException) {
                    val reason = permanentReason(ex) ?: throw ex
                    logger.info("Recurring expense {} paused: {}", id, reason)
                    occurrences.pause(id, reason)
                    return
                }
            if (!created) return
        }
        logger.warn("Recurring expense {} still has periods due after {} this run", id, MAX_PERIODS_PER_RUN)
    }

    // A failure no retry can fix; anything else may pass by the next run
    private fun permanentReason(ex: RuntimeException): String? =
        when (ex) {
            is BadRequestException, is UnauthorizedException -> ex.message
            else -> null
        }

    private companion object {
        const val MAX_PERIODS_PER_RUN = 500
    }
}
