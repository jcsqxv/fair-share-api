package com.devspace.fairshareapi.groups.repository

import com.devspace.fairshareapi.groups.domain.GroupJoinRequest
import com.devspace.fairshareapi.groups.domain.JoinRequestStatus
import org.springframework.data.jpa.repository.JpaRepository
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

    fun findByIdAndUserId(
        id: UUID,
        userId: UUID,
    ): GroupJoinRequest?

    fun findByIdAndGroupId(
        id: UUID,
        groupId: UUID,
    ): GroupJoinRequest?
}
