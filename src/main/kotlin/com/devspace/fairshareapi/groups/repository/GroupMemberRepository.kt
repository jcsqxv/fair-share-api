package com.devspace.fairshareapi.groups.repository

import com.devspace.fairshareapi.groups.domain.GroupMember
import com.devspace.fairshareapi.groups.domain.GroupStatus
import com.devspace.fairshareapi.groups.domain.MemberRole
import com.devspace.fairshareapi.groups.domain.MemberStatus
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant
import java.util.UUID

interface GroupMemberRepository : JpaRepository<GroupMember, UUID> {
    fun findByGroupIdAndUserId(
        groupId: UUID,
        userId: UUID,
    ): GroupMember?

    // Only the role, not the member: a member loaded here would be reused, unchanged, by later queries in the
    // same transaction, hiding changes that committed while it waited for the group's lock
    @Query("SELECT m.role FROM GroupMember m WHERE m.group.id = :groupId AND m.user.id = :userId AND m.status = :status")
    fun findRoleByGroupIdAndUserIdAndStatus(
        @Param("groupId") groupId: UUID,
        @Param("userId") userId: UUID,
        @Param("status") status: MemberStatus,
    ): MemberRole?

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

    fun countByGroupIdAndStatus(
        groupId: UUID,
        status: MemberStatus,
    ): Int

    /** How many groups of status [groupStatus] the person is a member of. */
    @Query("SELECT COUNT(m) FROM GroupMember m WHERE m.user.id = :userId AND m.status = :status AND m.group.status = :groupStatus")
    fun countGroups(
        @Param("userId") userId: UUID,
        @Param("status") status: MemberStatus,
        @Param("groupStatus") groupStatus: GroupStatus,
    ): Long

    @Query(
        "SELECT COUNT(m) > 0 FROM GroupMember m " +
            "WHERE m.user.id = :userId AND m.role = :role AND m.status = :status AND m.group.status = :groupStatus",
    )
    fun isAdminOfAnyGroup(
        @Param("userId") userId: UUID,
        @Param("role") role: MemberRole,
        @Param("status") status: MemberStatus,
        @Param("groupStatus") groupStatus: GroupStatus,
    ): Boolean

    fun existsByGroupIdAndUserIdAndStatus(
        groupId: UUID,
        userId: UUID,
        status: MemberStatus,
    ): Boolean

    fun existsByGroupIdAndUserIdAndStatusIn(
        groupId: UUID,
        userId: UUID,
        statuses: Collection<MemberStatus>,
    ): Boolean

    @Query("SELECT m.user.id FROM GroupMember m WHERE m.group.id = :groupId AND m.status = :status")
    fun findUserIdsByGroupIdAndStatus(
        @Param("groupId") groupId: UUID,
        @Param("status") status: MemberStatus,
    ): Set<UUID>

    // settled_up_at is written only here, by SQL: it is not mapped on GroupMember, so saving a member loaded
    // earlier can never put back an older time
    @Modifying
    @Query("UPDATE group_members SET settled_up_at = :at WHERE group_id = :groupId AND user_id = :userId", nativeQuery = true)
    fun recordSettledUp(
        @Param("groupId") groupId: UUID,
        @Param("userId") userId: UUID,
        @Param("at") at: Instant,
    ): Int

    /** When a payment of theirs was last confirmed that left them owing nothing, if ever. */
    @Query("SELECT settled_up_at FROM group_members WHERE group_id = :groupId AND user_id = :userId", nativeQuery = true)
    fun findSettledUpAt(
        @Param("groupId") groupId: UUID,
        @Param("userId") userId: UUID,
    ): Instant?

    /** The groups the person is an active member of, in id order, so their locks are always taken in the same order. */
    @Query("SELECT m.group.id FROM GroupMember m WHERE m.user.id = :userId AND m.status = :status ORDER BY m.group.id")
    fun findGroupIdsByUserIdAndStatus(
        @Param("userId") userId: UUID,
        @Param("status") status: MemberStatus,
    ): List<UUID>
}
