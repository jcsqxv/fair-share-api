package com.devspace.fairshareapi.expenses.repository

import com.devspace.fairshareapi.expenses.domain.ExpenseSplit
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.util.UUID

interface ExpenseSplitRepository : JpaRepository<ExpenseSplit, UUID> {
    @Query(
        value = "SELECT * FROM expense_splits WHERE expense_id IN (:expenseIds) AND user_id = :userId",
        nativeQuery = true,
    )
    fun findByExpenseIdInAndUserIdIncludingDeleted(
        @Param("expenseIds") expenseIds: List<UUID>,
        @Param("userId") userId: UUID,
    ): List<ExpenseSplit>
}
