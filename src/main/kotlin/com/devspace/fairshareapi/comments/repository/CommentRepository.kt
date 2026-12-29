package com.devspace.fairshareapi.comments.repository

import com.devspace.fairshareapi.comments.domain.Comment
import com.devspace.fairshareapi.comments.domain.CommentDeletion
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.EntityGraph
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.util.UUID

/** How many comments that weren't deleted an expense or a payment has. */
data class CommentCount(
    val onId: UUID,
    val comments: Long,
)

interface CommentRepository : JpaRepository<Comment, UUID> {
    // The id settles the order of comments of the same moment
    @EntityGraph(attributePaths = ["author"])
    fun findAllByExpenseIdOrderByCreatedAtDescIdDesc(
        expenseId: UUID,
        pageable: Pageable,
    ): Page<Comment>

    @EntityGraph(attributePaths = ["author"])
    fun findAllBySettlementIdOrderByCreatedAtDescIdDesc(
        settlementId: UUID,
        pageable: Pageable,
    ): Page<Comment>

    fun countByExpenseIdAndDeletionIsNull(expenseId: UUID): Long

    /** Those of [ids] that have any. */
    @Query(
        """
        SELECT new com.devspace.fairshareapi.comments.repository.CommentCount(c.expenseId, COUNT(c)) FROM Comment c
        WHERE c.expenseId IN :ids AND c.deletion IS NULL GROUP BY c.expenseId
        """,
    )
    fun countOnExpenses(
        @Param("ids") ids: Collection<UUID>,
    ): List<CommentCount>

    /** Those of [ids] that have any. */
    @Query(
        """
        SELECT new com.devspace.fairshareapi.comments.repository.CommentCount(c.settlementId, COUNT(c)) FROM Comment c
        WHERE c.settlementId IN :ids AND c.deletion IS NULL GROUP BY c.settlementId
        """,
    )
    fun countOnSettlements(
        @Param("ids") ids: Collection<UUID>,
    ): List<CommentCount>

    /** Everyone with a comment on this expense that wasn't deleted. */
    @Query("SELECT DISTINCT c.author.id FROM Comment c WHERE c.expenseId = :id AND c.deletion IS NULL")
    fun findAuthorIdsOnExpense(
        @Param("id") expenseId: UUID,
    ): List<UUID>

    /** Everyone with a comment on this payment that wasn't deleted. */
    @Query("SELECT DISTINCT c.author.id FROM Comment c WHERE c.settlementId = :id AND c.deletion IS NULL")
    fun findAuthorIdsOnSettlement(
        @Param("id") settlementId: UUID,
    ): List<UUID>

    /** Deletes a comment's text and leaves its trace; 0 when it was deleted already. */
    @Modifying(clearAutomatically = true)
    @Query("UPDATE Comment c SET c.text = NULL, c.deletion = :deletion WHERE c.id = :id AND c.deletion IS NULL")
    fun deleteText(
        @Param("id") id: UUID,
        @Param("deletion") deletion: CommentDeletion,
    ): Int

    /** The same for everything a person said, in every group. Returns which comments it was. */
    @Query(
        value = "UPDATE comments SET text = NULL, deletion = 'BY_AUTHOR' WHERE author_id = :authorId AND deletion IS NULL RETURNING id",
        nativeQuery = true,
    )
    fun deleteAllTextsBy(
        @Param("authorId") authorId: UUID,
    ): List<UUID>
}
