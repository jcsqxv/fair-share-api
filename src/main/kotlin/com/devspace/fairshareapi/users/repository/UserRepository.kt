package com.devspace.fairshareapi.users.repository


import com.devspace.fairshareapi.users.domain.User
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.util.*

interface UserRepository : JpaRepository<User, UUID> {

    fun findByEmail(email: String): User?

    @Query(
        """
        SELECT COUNT(*)
        FROM users u
        WHERE u.email = :email
        """, nativeQuery = true
    )
    fun getEmailUsageCount(@Param("email") email: String): Long

    @Query(
        """
        SELECT DISTINCT ei.provider_name
        FROM external_identities ei
        WHERE ei.user_id = :userId
        """, nativeQuery = true
    )
    fun getLinkedProvidersByUserId(@Param("userId") userId: UUID): Set<String>?
}
