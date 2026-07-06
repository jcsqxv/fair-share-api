package com.devspace.fairshareapi.groups.repository


import com.devspace.fairshareapi.groups.domain.GroupMember
import com.devspace.fairshareapi.groups.domain.MemberStatus
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.util.*

interface GroupMemberRepository : JpaRepository<GroupMember, UUID> {
    fun findByGroupIdAndUserIdAndStatus(groupId: UUID, userId: UUID, status: MemberStatus): GroupMember?

    fun existsByGroupIdAndUserIdAndStatus(groupId: UUID, userId: UUID, status: MemberStatus): Boolean

    @Query("SELECT m FROM GroupMember m JOIN FETCH m.user WHERE m.group.id = :groupId AND m.status = :status")
    fun findAllWithUserByGroupIdAndStatus(
        @Param("groupId") groupId: UUID,
        @Param("status") status: MemberStatus
    ): List<GroupMember>
}
