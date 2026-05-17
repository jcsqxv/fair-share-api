package com.devspace.fairshareapi.features.groups.repository

import com.devspace.fairshareapi.features.groups.domain.GroupMember
import com.devspace.fairshareapi.features.groups.domain.GroupMemberRole
import com.devspace.fairshareapi.features.groups.domain.GroupMemberStatus
import com.devspace.fairshareapi.features.groups.dto.GroupInfo
import org.springframework.data.jpa.repository.EntityGraph
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import java.util.*

interface GroupMemberRepository : JpaRepository<GroupMember, UUID> {

    fun findAllByStatus(status: GroupMemberStatus): List<GroupMember>

    @Query(
        """
        SELECT gm.group as groupEntity, COUNT(gm2.id) as memberCount
        FROM GroupMember gm
        JOIN GroupMember gm2 ON gm.group.id = gm2.group.id
        WHERE gm.userId = CAST(:userId AS uuid) 
        AND gm.status = :status
        AND gm2.status = 'ACTIVE'
        GROUP BY gm.group
    """
    )
    fun getGroupInfoByUserIdAndStatus(userId: UUID, status: GroupMemberStatus): List<GroupInfo>

    @EntityGraph(attributePaths = ["group"])
    fun findAllByGroup_IdAndStatus(groupId: UUID, status: GroupMemberStatus): List<GroupMember>

    @Query("""
        SELECT gm.role
        FROM GroupMember gm
        WHERE gm.group.id = :groupId AND gm.userId = :userId
        AND gm.status = 'ACTIVE'
    """)
    fun findGroupMemberRole(groupId: UUID, userId: UUID): GroupMemberRole?

    @Query("""
        SELECT gm
        FROM GroupMember gm
        WHERE gm.group.id = :groupId AND gm.userId = :userId
        AND gm.status = 'ACTIVE'
    """)
    @EntityGraph(attributePaths = ["group"])
    fun findGroupMember(groupId: UUID, userId: UUID): GroupMember?

    @Query("""
        SELECT COUNT(*) > 0
        FROM GroupMember gm
        JOIN User u ON gm.userId = u.id
        WHERE gm.group.id = :groupId
        AND u.email = :inviteeEmail
        AND gm.status = 'ACTIVE'
        AND gm.group.status = 'ACTIVE'
    """)
    fun existsActiveMembership(groupId: UUID, inviteeEmail: String): Boolean

    @Query("""
        SELECT COUNT(*) > 0
        FROM GroupMember gm
        WHERE gm.group.id = :groupId
        AND gm.userId = :userId
        AND gm.status = 'ACTIVE'
        AND gm.group.status = 'ACTIVE'
    """)
    fun existsActiveMembership(groupId: UUID, userId: UUID): Boolean
}
