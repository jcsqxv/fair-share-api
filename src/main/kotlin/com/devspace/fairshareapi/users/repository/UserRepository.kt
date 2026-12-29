package com.devspace.fairshareapi.users.repository

import com.devspace.fairshareapi.users.domain.User
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.EntityGraph
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant
import java.util.UUID

interface UserRepository : JpaRepository<User, UUID> {
    /**
     * Replaces the email if it still is [previous], as of a token issued at [issuedAt]. Of several requests that
     * bring the same new email at once, exactly one gets 1.
     */
    @Modifying
    @Query("UPDATE User u SET u.email = :email, u.emailFromTokenAt = :issuedAt WHERE u.id = :id AND u.email = :previous")
    fun replaceEmail(
        @Param("id") id: UUID,
        @Param("previous") previous: String,
        @Param("email") email: String,
        @Param("issuedAt") issuedAt: Instant,
    ): Int

    @EntityGraph(attributePaths = ["externalIdentities"])
    fun findByEmail(email: String): User?

    @EntityGraph(attributePaths = ["externalIdentities"])
    @Query("SELECT u FROM User u WHERE u.id = :id")
    fun findByIdWithIdentities(
        @Param("id") id: UUID,
    ): User?

    // Two avatar changes at once would otherwise both read the same old key and leave an image behind
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @EntityGraph(attributePaths = ["externalIdentities"])
    @Query("SELECT u FROM User u WHERE u.id = :id")
    fun findByIdForUpdate(
        @Param("id") id: UUID,
    ): User?
}
