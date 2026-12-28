package com.devspace.fairshareapi.expenses.repository

import com.devspace.fairshareapi.expenses.domain.ExpenseSplit
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.util.UUID

interface ExpenseSplitRepository : JpaRepository<ExpenseSplit, UUID> {
    // fk() compares the column itself; s.expense.id would join the expense and
    // apply its @SQLRestriction, hiding the splits of a soft-deleted expense
    @Query(
        """
        SELECT s FROM ExpenseSplit s JOIN FETCH s.user u
        WHERE fk(s.expense) = :expenseId
        ORDER BY u.displayName, s.id
    """,
    )
    fun findAllWithUserByExpenseId(
        @Param("expenseId") expenseId: UUID,
    ): List<ExpenseSplit>

    // An edit replaces every share; the audit entry keeps the old ones
    @Modifying(flushAutomatically = true, clearAutomatically = false)
    @Query("DELETE FROM ExpenseSplit s WHERE fk(s.expense) = :expenseId")
    fun deleteAllByExpenseId(
        @Param("expenseId") expenseId: UUID,
    ): Int

    @Query(
        value = "SELECT * FROM expense_splits WHERE expense_id IN (:expenseIds) AND user_id = :userId",
        nativeQuery = true,
    )
    fun findByExpenseIdInAndUserIdIncludingDeleted(
        @Param("expenseIds") expenseIds: List<UUID>,
        @Param("userId") userId: UUID,
    ): List<ExpenseSplit>
}
