package com.devspace.fairshareapi.features.auth.repository

import com.devspace.fairshareapi.features.auth.domain.RefreshToken
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.Instant
import java.util.*

interface RefreshTokenRepository : JpaRepository<RefreshToken, UUID> {
    fun findByJti(jti: UUID): RefreshToken?

    @Modifying
    @Query(
        """
        UPDATE RefreshToken rt
        SET rt.revokedAt = :now
        WHERE rt.jti = :jti AND rt.revokedAt IS NULL
    """
    )
    fun revokeByJti(jti: UUID, now: Instant): Int

    @Modifying
    @Query(
        """
            UPDATE RefreshToken rt
            SET rt.revokedAt = :now
            WHERE rt.userId = :userId AND rt.revokedAt IS NULL
        """
    )
    fun revokeAllByUserId(userId: UUID, now: Instant): Int
}
