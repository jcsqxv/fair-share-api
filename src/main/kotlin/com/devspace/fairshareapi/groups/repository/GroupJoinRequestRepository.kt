package com.devspace.fairshareapi.groups.repository

import com.devspace.fairshareapi.groups.domain.GroupJoinRequest
import com.devspace.fairshareapi.groups.domain.JoinRequestStatus
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.util.UUID

interface GroupJoinRequestRepository : JpaRepository<GroupJoinRequest, UUID> {
    fun findByGroupIdAndUserIdAndStatus(
        groupId: UUID,
        userId: UUID,
        status: JoinRequestStatus,
    ): GroupJoinRequest?

    fun findAllByGroupIdAndStatusOrderByCreatedAtDesc(
        groupId: UUID,
        status: JoinRequestStatus,
    ): List<GroupJoinRequest>

    fun findAllByUserIdOrderByCreatedAtDesc(userId: UUID): List<GroupJoinRequest>

    /** Only the person's id, so that the request is first loaded after the locks. */
    @Query("SELECT r.userId FROM GroupJoinRequest r WHERE r.id = :id AND r.groupId = :groupId")
    fun findUserId(
        @Param("id") id: UUID,
        @Param("groupId") groupId: UUID,
    ): UUID?

    fun findByIdAndUserId(
        id: UUID,
        userId: UUID,
    ): GroupJoinRequest?

    fun findByIdAndGroupId(
        id: UUID,
        groupId: UUID,
    ): GroupJoinRequest?
}
