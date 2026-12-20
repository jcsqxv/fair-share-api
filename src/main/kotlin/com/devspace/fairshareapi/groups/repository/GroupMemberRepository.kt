package com.devspace.fairshareapi.groups.repository

import com.devspace.fairshareapi.groups.domain.GroupMember
import com.devspace.fairshareapi.groups.domain.MemberStatus
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.util.UUID

interface GroupMemberRepository : JpaRepository<GroupMember, UUID> {
    fun findByGroupIdAndUserId(
        groupId: UUID,
        userId: UUID,
    ): GroupMember?

    fun findByGroupIdAndUserIdAndStatus(
        groupId: UUID,
        userId: UUID,
        status: MemberStatus,
    ): GroupMember?

    @Query("SELECT m FROM GroupMember m JOIN FETCH m.user WHERE m.group.id = :groupId AND m.status = :status")
    fun findAllWithUserByGroupIdAndStatus(
        @Param("groupId") groupId: UUID,
        @Param("status") status: MemberStatus,
    ): List<GroupMember>

    @Query(
        """
        SELECT m FROM GroupMember m JOIN FETCH m.user
        WHERE m.group.id = :groupId
        ORDER BY CASE WHEN m.status = 'ACTIVE' THEN 0 ELSE 1 END, m.joinedAt ASC
    """,
    )
    fun findAllWithUserByGroupIdSorted(
        @Param("groupId") groupId: UUID,
    ): List<GroupMember>

    fun existsByGroupIdAndUserIdAndStatus(
        groupId: UUID,
        userId: UUID,
        status: MemberStatus,
    ): Boolean
}
