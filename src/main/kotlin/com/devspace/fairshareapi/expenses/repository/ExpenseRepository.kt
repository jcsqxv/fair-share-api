package com.devspace.fairshareapi.expenses.repository

import com.devspace.fairshareapi.expenses.domain.Expense
import jakarta.persistence.LockModeType
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.LocalDate
import java.util.UUID

interface ExpenseRepository : JpaRepository<Expense, UUID> {
    fun findByIdAndGroupId(
        id: UUID,
        groupId: UUID,
    ): Expense?

    fun findAllByGroupId(groupId: UUID): List<Expense>

    // Locks the row, so a second delete or edit waits and then sees the first one's result
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT e FROM Expense e WHERE e.id = :id AND e.group.id = :groupId")
    fun findByIdAndGroupIdForUpdate(
        @Param("id") id: UUID,
        @Param("groupId") groupId: UUID,
    ): Expense?

    // bypasses @SQLRestriction to include soft-deleted
    @Query(
        value = "SELECT * FROM expenses WHERE group_id = :groupId",
        nativeQuery = true,
    )
    fun findAllByGroupIdIncludingDeleted(groupId: UUID): List<Expense>

    // bypasses @SQLRestriction to include soft-deleted
    @Query(
        value = "SELECT * FROM expenses WHERE id = :id AND group_id = :groupId",
        nativeQuery = true,
    )
    fun findByIdAndGroupIdIncludingDeleted(
        @Param("id") id: UUID,
        @Param("groupId") groupId: UUID,
    ): Expense?

    @Query(
        value = """
            SELECT * FROM expenses e
            WHERE e.group_id = :groupId
              AND (CAST(:category AS text) IS NULL OR e.category = :category)
              AND (CAST(:payerId AS uuid) IS NULL OR e.payer_id = :payerId)
              AND (CAST(:fromDate AS date) IS NULL OR e.expense_date >= :fromDate)
              AND (CAST(:toDate AS date) IS NULL OR e.expense_date <= :toDate)
              AND (:includeDeleted = TRUE OR e.deleted_at IS NULL)
        """,
        countQuery = """
            SELECT COUNT(*) FROM expenses e
            WHERE e.group_id = :groupId
              AND (CAST(:category AS text) IS NULL OR e.category = :category)
              AND (CAST(:payerId AS uuid) IS NULL OR e.payer_id = :payerId)
              AND (CAST(:fromDate AS date) IS NULL OR e.expense_date >= :fromDate)
              AND (CAST(:toDate AS date) IS NULL OR e.expense_date <= :toDate)
              AND (:includeDeleted = TRUE OR e.deleted_at IS NULL)
        """,
        nativeQuery = true,
    )
    fun findExpenses(
        @Param("groupId") groupId: UUID,
        @Param("category") category: String?,
        @Param("payerId") payerId: UUID?,
        @Param("fromDate") fromDate: LocalDate?,
        @Param("toDate") toDate: LocalDate?,
        @Param("includeDeleted") includeDeleted: Boolean,
        pageable: Pageable,
    ): Page<Expense>
}
