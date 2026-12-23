package com.devspace.fairshareapi.expenses.recurring.repository

import com.devspace.fairshareapi.expenses.recurring.domain.RecurringExpense
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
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
}
