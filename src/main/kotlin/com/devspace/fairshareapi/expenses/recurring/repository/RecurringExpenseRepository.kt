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
    /**
     * Counts the version up and returns the new one. With an [expected] version, only while that is still the
     * current one, and null when it isn't: the database compares and counts in one statement, so of several edits
     * made on the same version only one gets through.
     */
    @Query(
        value = """
            UPDATE recurring_expenses SET version = version + 1
            WHERE id = :id AND version = COALESCE(CAST(:expected AS bigint), version)
            RETURNING version
        """,
        nativeQuery = true,
    )
    fun countUp(
        @Param("id") id: UUID,
        @Param("expected") expected: Long? = null,
    ): Long?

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
