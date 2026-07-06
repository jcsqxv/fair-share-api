package com.devspace.fairshareapi.groups.repository

import com.devspace.fairshareapi.groups.domain.GroupInvite
import com.devspace.fairshareapi.groups.domain.InviteCodeDuration
import org.springframework.data.jpa.repository.EntityGraph
import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

interface GroupInviteRepository : JpaRepository<GroupInvite, UUID> {
    @EntityGraph(attributePaths = ["group", "group.createdBy"])
    fun findByCodeAndActiveTrue(code: String): GroupInvite?

    @EntityGraph(attributePaths = ["createdBy"])
    fun findByGroupIdAndDurationAndActiveTrue(
        groupId: UUID,
        duration: InviteCodeDuration,
    ): GroupInvite?

    @EntityGraph(attributePaths = ["group", "createdBy"])
    fun findAllByGroupId(groupId: UUID): List<GroupInvite>
}
