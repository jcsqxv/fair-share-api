package com.devspace.fairshareapi.groups.repository

import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.groups.domain.GroupStatus
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.EntityGraph
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.util.UUID

interface GroupRepository : JpaRepository<Group, UUID> {
    @Query("SELECT g.status FROM Group g WHERE g.id = :id")
    fun findStatusById(
        @Param("id") id: UUID,
    ): GroupStatus?

    @Query("SELECT g.name FROM Group g WHERE g.id = :id")
    fun findNameById(
        @Param("id") id: UUID,
    ): String?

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
