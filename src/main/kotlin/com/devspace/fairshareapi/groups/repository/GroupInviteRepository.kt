package com.devspace.fairshareapi.groups.repository

import com.devspace.fairshareapi.groups.domain.GroupInvite
import com.devspace.fairshareapi.groups.domain.InviteCodeDuration
import org.springframework.data.jpa.repository.EntityGraph
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant
import java.util.UUID

interface GroupInviteRepository : JpaRepository<GroupInvite, UUID> {
    @EntityGraph(attributePaths = ["group", "group.createdBy"])
    fun findByCodeAndActiveTrue(code: String): GroupInvite?

    /** Only the group's id, so that nothing is loaded before the group is locked. */
    @Query("SELECT i.group.id FROM GroupInvite i WHERE i.code = :code AND i.active = true")
    fun findGroupIdByCode(
        @Param("code") code: String,
    ): UUID?

    @EntityGraph(attributePaths = ["createdBy"])
    fun findByGroupIdAndDurationAndActiveTrue(
        groupId: UUID,
        duration: InviteCodeDuration,
    ): GroupInvite?

    @EntityGraph(attributePaths = ["createdBy"])
    fun findAllByGroupId(groupId: UUID): List<GroupInvite>

    @EntityGraph(attributePaths = ["createdBy"])
    fun findAllByGroupIdAndActiveTrueAndExpiresAtAfter(
        groupId: UUID,
        now: Instant,
    ): List<GroupInvite>
}
