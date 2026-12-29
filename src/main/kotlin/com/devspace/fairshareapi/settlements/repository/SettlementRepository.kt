package com.devspace.fairshareapi.settlements.repository

import com.devspace.fairshareapi.settlements.domain.Settlement
import com.devspace.fairshareapi.settlements.domain.SettlementStatus
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant
import java.util.UUID

/** What tells whether a payment has changed since it was read; its payer never does. */
data class SettlementState(
    val payerId: UUID,
    val status: SettlementStatus,
    val proofSentAt: Instant?,
    val resolvedAt: Instant?,
    val closedAt: Instant?,
)

interface SettlementRepository : JpaRepository<Settlement, UUID> {
    fun findByIdAndGroupId(
        id: UUID,
        groupId: UUID,
    ): Settlement?

    fun existsByGroupIdAndPayerIdAndRecipientIdAndStatus(
        groupId: UUID,
        payerId: UUID,
        recipientId: UUID,
        status: SettlementStatus,
    ): Boolean

    /** Only what changes, so no settlement is loaded (and later reused, stale) before the group's lock. */
    @Query(
        """
        SELECT new com.devspace.fairshareapi.settlements.repository.SettlementState(s.payerId, s.status, s.proofSentAt, s.resolvedAt, s.closedAt)
        FROM Settlement s WHERE s.id = :id AND s.groupId = :groupId
        """,
    )
    fun findState(
        @Param("id") id: UUID,
        @Param("groupId") groupId: UUID,
    ): SettlementState?

    /** The disputed payments from one person to another that aren't closed: at most one. */
    @Query(
        """
        SELECT s.id FROM Settlement s
        WHERE s.groupId = :groupId AND s.payerId = :payerId AND s.recipientId = :recipientId
          AND s.status = 'DISPUTED' AND s.closedAt IS NULL
        """,
    )
    fun findOpenDisputes(
        @Param("groupId") groupId: UUID,
        @Param("payerId") payerId: UUID,
        @Param("recipientId") recipientId: UUID,
    ): List<UUID>

    fun existsByIdInAndStatus(
        ids: Collection<UUID>,
        status: SettlementStatus,
    ): Boolean

    /** Closes the payer's open disputes in the group, only those with [recipientId] if given. Under the group's lock. */
    @Modifying
    @Query(
        """
        UPDATE settlements SET closed_at = :at
        WHERE group_id = :groupId AND payer_id = :payerId AND status = 'DISPUTED' AND closed_at IS NULL
          AND recipient_id = COALESCE(CAST(:recipientId AS uuid), recipient_id)
        """,
        nativeQuery = true,
    )
    fun closeDisputes(
        @Param("groupId") groupId: UUID,
        @Param("payerId") payerId: UUID,
        @Param("recipientId") recipientId: UUID?,
        @Param("at") at: Instant,
    ): Int

    /**
     * A page of the group's settlements in any of [statuses], involving [userId] as payer or recipient if given, and
     * matching [pattern] (see `SearchPattern`) if given.
     */
    @Query(
        """
        SELECT s FROM Settlement s
        WHERE s.groupId = :groupId
          AND s.status IN :statuses
          AND (:userId IS NULL OR s.payerId = :userId OR s.recipientId = :userId)
          AND (CAST(:pattern AS string) IS NULL
              OR LOWER(s.note) LIKE LOWER(CAST(:pattern AS string)) ESCAPE '\'
              OR LOWER(s.proofReference) LIKE LOWER(CAST(:pattern AS string)) ESCAPE '\'
              OR EXISTS (SELECT 1 FROM User u WHERE u.id IN (s.payerId, s.recipientId)
                         AND LOWER(u.displayName) LIKE LOWER(CAST(:pattern AS string)) ESCAPE '\'))
        """,
    )
    fun findForList(
        @Param("groupId") groupId: UUID,
        @Param("statuses") statuses: Collection<SettlementStatus>,
        @Param("userId") userId: UUID?,
        @Param("pattern") pattern: String?,
        pageable: Pageable,
    ): Page<Settlement>

    /** Pending settlements in the group that name [userId] as payer or recipient. */
    @Query(
        "SELECT COUNT(s) FROM Settlement s WHERE s.groupId = :groupId AND s.status = 'PENDING' AND (s.payerId = :userId OR s.recipientId = :userId)",
    )
    fun countPending(
        @Param("groupId") groupId: UUID,
        @Param("userId") userId: UUID,
    ): Long

    /** What [userId] has sent in settlements that await confirmation. */
    @Query(
        "SELECT COALESCE(SUM(s.amount), 0) FROM Settlement s WHERE s.groupId = :groupId AND s.payerId = :userId AND s.status = 'PENDING'",
    )
    fun sumPendingPaidBy(
        @Param("groupId") groupId: UUID,
        @Param("userId") userId: UUID,
    ): Long

    /** What [userId] is due in settlements that await their confirmation. */
    @Query(
        "SELECT COALESCE(SUM(s.amount), 0) FROM Settlement s WHERE s.groupId = :groupId AND s.recipientId = :userId AND s.status = 'PENDING'",
    )
    fun sumPendingReceivedBy(
        @Param("groupId") groupId: UUID,
        @Param("userId") userId: UUID,
    ): Long
}
