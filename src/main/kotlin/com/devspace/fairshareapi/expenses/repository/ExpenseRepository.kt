package com.devspace.fairshareapi.expenses.repository

import com.devspace.fairshareapi.expenses.domain.Expense
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import java.util.UUID

interface ExpenseRepository : JpaRepository<Expense, UUID> {
    fun findByIdAndGroupId(
        id: UUID,
        groupId: UUID,
    ): Expense?

    fun findAllByGroupId(groupId: UUID): List<Expense>

    // bypasses @SQLRestriction to include soft-deleted
    @Query(
        value = "SELECT * FROM expenses WHERE group_id = :groupId",
        nativeQuery = true,
    )
    fun findAllByGroupIdIncludingDeleted(groupId: UUID): List<Expense>
}
