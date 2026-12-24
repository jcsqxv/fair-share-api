package com.devspace.fairshareapi.expenses.recurring.repository

import com.devspace.fairshareapi.expenses.recurring.domain.RecurringExpense
import com.devspace.fairshareapi.expenses.recurring.domain.RecurringExpenseStatus
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.LocalDate
import java.util.UUID

interface RecurringExpenseRepository : JpaRepository<RecurringExpense, UUID> {
    fun findByIdAndGroupId(
        id: UUID,
        groupId: UUID,
    ): RecurringExpense?

    fun findByGroupId(
        groupId: UUID,
        pageable: Pageable,
    ): Page<RecurringExpense>

    /** Active templates due on or before [today], soonest first. */
    @Query(
        "SELECT r.id FROM RecurringExpense r WHERE r.status = :status AND r.nextDueDate <= :today ORDER BY r.nextDueDate, r.id",
    )
    fun findDueIds(
        @Param("today") today: LocalDate,
        @Param("status") status: RecurringExpenseStatus = RecurringExpenseStatus.ACTIVE,
    ): List<UUID>

    @Query("SELECT r.groupId FROM RecurringExpense r WHERE r.id = :id")
    fun findGroupId(
        @Param("id") id: UUID,
    ): UUID?
}
