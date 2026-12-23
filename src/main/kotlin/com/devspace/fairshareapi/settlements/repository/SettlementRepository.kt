package com.devspace.fairshareapi.settlements.repository

import com.devspace.fairshareapi.settlements.domain.Settlement
import com.devspace.fairshareapi.settlements.domain.SettlementStatus
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.util.UUID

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

    /** A page of the group's settlements in any of [statuses], involving [userId] as payer or recipient if given. */
    @Query(
        """
        SELECT s FROM Settlement s
        WHERE s.groupId = :groupId
          AND s.status IN :statuses
          AND (:userId IS NULL OR s.payerId = :userId OR s.recipientId = :userId)
        """,
    )
    fun findForList(
        @Param("groupId") groupId: UUID,
        @Param("statuses") statuses: Collection<SettlementStatus>,
        @Param("userId") userId: UUID?,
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
