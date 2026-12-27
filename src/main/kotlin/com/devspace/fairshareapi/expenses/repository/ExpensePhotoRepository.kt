package com.devspace.fairshareapi.expenses.repository

import com.devspace.fairshareapi.expenses.domain.ExpensePhoto
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.util.UUID

interface ExpensePhotoRepository : JpaRepository<ExpensePhoto, UUID> {
    /** Oldest first. fk() compares the column itself, so the photos of a soft-deleted expense are found too. */
    @Query(
        """
        SELECT p FROM ExpensePhoto p JOIN FETCH p.addedBy
        WHERE fk(p.expense) = :expenseId
        ORDER BY p.addedAt, p.id
    """,
    )
    fun findAllWithUserByExpenseId(
        @Param("expenseId") expenseId: UUID,
    ): List<ExpensePhoto>

    @Query("SELECT p FROM ExpensePhoto p WHERE p.id = :id AND fk(p.expense) = :expenseId")
    fun findByIdAndExpenseId(
        @Param("id") id: UUID,
        @Param("expenseId") expenseId: UUID,
    ): ExpensePhoto?

    @Query("SELECT COUNT(p) > 0 FROM ExpensePhoto p WHERE fk(p.expense) = :expenseId AND p.sha256 = :sha256")
    fun existsByExpenseIdAndSha256(
        @Param("expenseId") expenseId: UUID,
        @Param("sha256") sha256: String,
    ): Boolean

    @Query("SELECT COUNT(p) FROM ExpensePhoto p WHERE fk(p.expense) = :expenseId")
    fun countByExpenseId(
        @Param("expenseId") expenseId: UUID,
    ): Long
}
