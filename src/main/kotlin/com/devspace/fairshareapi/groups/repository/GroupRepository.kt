package com.devspace.fairshareapi.groups.repository

import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.groups.dto.GroupSummaryDTO
import org.springframework.data.jpa.repository.EntityGraph
import org.springframework.data.jpa.repository.JpaRepository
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
            COUNT(m.id), 
            g.createdAt
        )
        FROM Group g 
        JOIN GroupMember m ON m.group.id = g.id
        WHERE m.user.id = :userId 
        AND m.status = 'ACTIVE' 
        GROUP BY g.id, g.name, g.description, g.currency, g.status, g.createdAt
    """,
    )
    fun findGroupSummariesByUserId(
        @Param("userId") userId: UUID,
    ): List<GroupSummaryDTO>

    @EntityGraph(attributePaths = ["createdBy"])
    @Query("SELECT g FROM Group g WHERE g.id = :id")
    fun findByIdWithCreatedBy(
        @Param("id") id: UUID,
    ): Group?
}
