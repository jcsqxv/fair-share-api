package com.devspace.fairshareapi.expenses.objections.repository

import com.devspace.fairshareapi.expenses.objections.domain.ExpenseObjection
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.util.UUID

interface ExpenseObjectionRepository : JpaRepository<ExpenseObjection, UUID> {
    /** Ended ones too, oldest first. fk() compares the column itself, so those of a soft-deleted expense are found too. */
    @Query(
        """
        SELECT o FROM ExpenseObjection o JOIN FETCH o.user LEFT JOIN FETCH o.answeredBy
        WHERE fk(o.expense) = :expenseId
        ORDER BY o.createdAt, o.id
    """,
    )
    fun findAllWithPeopleByExpenseId(
        @Param("expenseId") expenseId: UUID,
    ): List<ExpenseObjection>
}
