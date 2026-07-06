package com.devspace.fairshareapi.users.repository

import com.devspace.fairshareapi.users.domain.User
import org.springframework.data.jpa.repository.EntityGraph
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.util.UUID

interface UserRepository : JpaRepository<User, UUID> {
    @EntityGraph(attributePaths = ["externalIdentities"])
    fun findByEmail(email: String): User?

    @EntityGraph(attributePaths = ["externalIdentities"])
    @Query("SELECT u FROM User u WHERE u.id = :id")
    fun findByIdWithIdentities(
        @Param("id") id: UUID,
    ): User?
}
