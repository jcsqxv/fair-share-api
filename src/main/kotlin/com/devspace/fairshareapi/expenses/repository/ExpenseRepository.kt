package com.devspace.fairshareapi.expenses.repository

import com.devspace.fairshareapi.expenses.domain.Expense
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.LocalDate
import java.util.UUID

/** The stored currency and date of an expense, read before the group lock to decide whether an edit needs a new rate. */
data class ExpenseRateKey(
    val originalCurrency: String,
    val expenseDate: LocalDate,
) {
    fun matches(
        currency: String,
        date: LocalDate,
    ) = originalCurrency.equals(currency, ignoreCase = true) && expenseDate == date
}

interface ExpenseRepository : JpaRepository<Expense, UUID> {
    /**
     * Counts the version up and returns the new one. With an [expected] version, only while that is still the
     * current one, and null when it isn't: the database compares and counts in one statement, so of several edits
     * made on the same version only one gets through.
     */
    @Query(
        value = """
            UPDATE expenses SET version = version + 1
            WHERE id = :id AND version = COALESCE(CAST(:expected AS bigint), version)
            RETURNING version
        """,
        nativeQuery = true,
    )
    fun countUp(
        @Param("id") id: UUID,
        @Param("expected") expected: Long? = null,
    ): Long?

    /** Whether a recurring expense has created its expense for [date], deleted or not. */
    @Query(
        value = "SELECT EXISTS (SELECT 1 FROM expenses WHERE recurring_expense_id = :id AND occurrence_date = :date)",
        nativeQuery = true,
    )
    fun existsOccurrence(
        @Param("id") recurringExpenseId: UUID,
        @Param("date") date: LocalDate,
    ): Boolean

    /** Who added an expense, read before the group lock to check who may add a photo. */
    @Query("SELECT e.createdBy.id FROM Expense e WHERE e.id = :id AND e.group.id = :groupId")
    fun findCreatedById(
        @Param("id") id: UUID,
        @Param("groupId") groupId: UUID,
    ): UUID?

    @Query(
        """
        SELECT new com.devspace.fairshareapi.expenses.repository.ExpenseRateKey(e.originalCurrency, e.expenseDate)
        FROM Expense e WHERE e.id = :id AND e.group.id = :groupId
    """,
    )
    fun findRateKey(
        @Param("id") id: UUID,
        @Param("groupId") groupId: UUID,
    ): ExpenseRateKey?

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

    // bypasses @SQLRestriction to include soft-deleted
    @Query(
        value = "SELECT * FROM expenses WHERE id = :id AND group_id = :groupId",
        nativeQuery = true,
    )
    fun findByIdAndGroupIdIncludingDeleted(
        @Param("id") id: UUID,
        @Param("groupId") groupId: UUID,
    ): Expense?

    /** A page of the group's expenses; a null filter doesn't filter. [pattern] comes from `SearchPattern`. */
    @Query(
        value = """
            SELECT * FROM expenses e
            WHERE e.group_id = :groupId
              AND (CAST(:category AS text) IS NULL OR lower(e.category) = lower(:category))
              AND (CAST(:payerId AS uuid) IS NULL OR EXISTS (SELECT 1 FROM expense_payers p WHERE p.expense_id = e.id AND p.user_id = :payerId))
              AND (CAST(:fromDate AS date) IS NULL OR e.expense_date >= :fromDate)
              AND (CAST(:toDate AS date) IS NULL OR e.expense_date <= :toDate)
              AND (:includeDeleted = TRUE OR e.deleted_at IS NULL)
              AND (CAST(:pattern AS text) IS NULL
                  OR lower(e.title) LIKE lower(:pattern)
                  OR lower(e.category) LIKE lower(:pattern)
                  OR lower(e.notes) LIKE lower(:pattern)
                  OR EXISTS (SELECT 1 FROM expense_payers p JOIN users u ON u.id = p.user_id
                             WHERE p.expense_id = e.id AND lower(u.display_name) LIKE lower(:pattern)))
        """,
        countQuery = """
            SELECT COUNT(*) FROM expenses e
            WHERE e.group_id = :groupId
              AND (CAST(:category AS text) IS NULL OR lower(e.category) = lower(:category))
              AND (CAST(:payerId AS uuid) IS NULL OR EXISTS (SELECT 1 FROM expense_payers p WHERE p.expense_id = e.id AND p.user_id = :payerId))
              AND (CAST(:fromDate AS date) IS NULL OR e.expense_date >= :fromDate)
              AND (CAST(:toDate AS date) IS NULL OR e.expense_date <= :toDate)
              AND (:includeDeleted = TRUE OR e.deleted_at IS NULL)
              AND (CAST(:pattern AS text) IS NULL
                  OR lower(e.title) LIKE lower(:pattern)
                  OR lower(e.category) LIKE lower(:pattern)
                  OR lower(e.notes) LIKE lower(:pattern)
                  OR EXISTS (SELECT 1 FROM expense_payers p JOIN users u ON u.id = p.user_id
                             WHERE p.expense_id = e.id AND lower(u.display_name) LIKE lower(:pattern)))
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
        @Param("pattern") pattern: String?,
        pageable: Pageable,
    ): Page<Expense>

    /**
     * The categories of a group's expenses, leaving out deleted ones: one for each whatever the case, in the
     * spelling used most often, or most recently on a tie. In alphabetical order.
     */
    @Query(
        value = """
            SELECT category FROM (
                SELECT e.category, ROW_NUMBER() OVER (
                    PARTITION BY lower(e.category)
                    ORDER BY COUNT(*) DESC, MAX(e.created_at) DESC, e.category
                ) AS spelling
                FROM expenses e
                WHERE e.group_id = :groupId AND e.deleted_at IS NULL AND e.category IS NOT NULL
                GROUP BY e.category
            ) spellings
            WHERE spelling = 1
            ORDER BY lower(category)
        """,
        nativeQuery = true,
    )
    fun findCategories(
        @Param("groupId") groupId: UUID,
    ): List<String>
}
