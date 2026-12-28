package com.devspace.fairshareapi.expenses.recurring.domain

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** When a recurring expense falls due. Dates are UTC days, as expense dates are. */
object Schedule {
    /** The first due date on or after [date], counting from [startDate]; null once past [endDate]. */
    fun firstOnOrAfter(
        frequency: Frequency,
        dayOfMonth: Int?,
        startDate: LocalDate,
        endDate: LocalDate?,
        date: LocalDate,
    ): LocalDate? {
        val from = maxOf(startDate, date)
        val due =
            when (frequency) {
                Frequency.WEEKLY -> {
                    val days = ChronoUnit.DAYS.between(startDate, from)
                    startDate.plusDays((days + 6) / 7 * 7)
                }

                Frequency.MONTHLY -> {
                    val day = requireNotNull(dayOfMonth)
                    from.withDayOfMonth(day).let { if (it.isBefore(from)) it.plusMonths(1) else it }
                }
            }
        return due.takeUnless { endDate != null && it.isAfter(endDate) }
    }

    /** The due date after [occurrence]; null once past [endDate]. */
    fun after(
        frequency: Frequency,
        dayOfMonth: Int?,
        startDate: LocalDate,
        endDate: LocalDate?,
        occurrence: LocalDate,
    ): LocalDate? = firstOnOrAfter(frequency, dayOfMonth, startDate, endDate, occurrence.plusDays(1))
}
