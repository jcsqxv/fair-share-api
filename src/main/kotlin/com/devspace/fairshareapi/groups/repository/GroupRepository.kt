package com.devspace.fairshareapi.groups.repository

import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.groups.domain.GroupStatus
import com.devspace.fairshareapi.groups.dto.GroupSummaryDTO
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.EntityGraph
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.util.UUID

interface GroupRepository : JpaRepository<Group, UUID> {
    @Query(
        """
        SELECT new com.devspace.fairshareapi.groups.dto.GroupSummaryDTO(
            g.id,
            g.name,
            g.description,
            g.currency,
            g.status,
            (SELECT COUNT(m2.id) FROM GroupMember m2 WHERE m2.group.id = g.id AND m2.status = 'ACTIVE'),
            g.createdAt
        )
        FROM Group g
        JOIN GroupMember m ON m.group.id = g.id
        WHERE m.user.id = :userId
        AND m.status = 'ACTIVE'
    """,
    )
    fun findGroupSummariesByUserId(
        @Param("userId") userId: UUID,
    ): List<GroupSummaryDTO>

    @Query("SELECT g.status FROM Group g WHERE g.id = :id")
    fun findStatusById(
        @Param("id") id: UUID,
    ): GroupStatus?

    @Query("SELECT g.currency FROM Group g WHERE g.id = :id")
    fun findCurrencyById(
        @Param("id") id: UUID,
    ): String?

    // Changes to one group take this lock first, so they happen one at a time (see GroupService.internalLockGroup)
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT g FROM Group g WHERE g.id = :id")
    fun findByIdForUpdate(
        @Param("id") id: UUID,
    ): Group?

    @EntityGraph(attributePaths = ["createdBy"])
    @Query("SELECT g FROM Group g WHERE g.id = :id")
    fun findByIdWithCreatedBy(
        @Param("id") id: UUID,
    ): Group?
}
