package com.devspace.fairshareapi.features.account.repository

import com.devspace.fairshareapi.features.account.domain.User
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.util.*

interface UserRepository : JpaRepository<User, UUID> {

    fun findByEmail(email: String): User?

    @Query(
        """
    SELECT COUNT(*)
    FROM users u LEFT JOIN oauth_accounts oa ON oa.user_id = u.id
    WHERE u.email = :email OR oa.email = :email
    """, nativeQuery = true
    )
    fun getEmailUsageCount(@Param("email") email: String): Long

    @Query(
        """
        SELECT oa.provider
        FROM oauth_accounts oa
        WHERE oa.user_id = :userId
    """, nativeQuery = true
    )
    fun getOAuthProvidersByUserId(@Param("userId") userId: UUID): Set<String>?
}
