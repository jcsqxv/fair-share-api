package com.devspace.fairshareapi.expenses.repository

import com.devspace.fairshareapi.expenses.domain.ExpensePayer
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.util.UUID

interface ExpensePayerRepository : JpaRepository<ExpensePayer, UUID> {
    // fk() compares the column itself, so the payers of a soft-deleted expense are found too
    @Query(
        """
        SELECT p FROM ExpensePayer p JOIN FETCH p.user u
        WHERE fk(p.expense) = :expenseId
        ORDER BY u.displayName, p.id
    """,
    )
    fun findAllWithUserByExpenseId(
        @Param("expenseId") expenseId: UUID,
    ): List<ExpensePayer>

    @Query(
        """
        SELECT p FROM ExpensePayer p JOIN FETCH p.user u
        WHERE fk(p.expense) IN :expenseIds
        ORDER BY u.displayName, p.id
    """,
    )
    fun findAllWithUserByExpenseIdIn(
        @Param("expenseIds") expenseIds: Collection<UUID>,
    ): List<ExpensePayer>

    @Query("SELECT p FROM ExpensePayer p WHERE fk(p.expense) = :expenseId AND fk(p.user) = :userId")
    fun findByExpenseIdAndUserId(
        @Param("expenseId") expenseId: UUID,
        @Param("userId") userId: UUID,
    ): ExpensePayer?

    /** A scalar check, safe to run before the group's lock. */
    @Query("SELECT COUNT(p) > 0 FROM ExpensePayer p WHERE fk(p.expense) = :expenseId AND fk(p.user) = :userId")
    fun isPayer(
        @Param("expenseId") expenseId: UUID,
        @Param("userId") userId: UUID,
    ): Boolean

    // An edit replaces every payer; the audit entry keeps the old ones
    @Modifying(flushAutomatically = true, clearAutomatically = false)
    @Query("DELETE FROM ExpensePayer p WHERE fk(p.expense) = :expenseId")
    fun deleteAllByExpenseId(
        @Param("expenseId") expenseId: UUID,
    ): Int
}
