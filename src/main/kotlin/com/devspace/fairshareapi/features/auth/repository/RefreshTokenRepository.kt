package com.devspace.fairshareapi.features.auth.repository

import com.devspace.fairshareapi.features.auth.domain.RefreshToken
import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

interface RefreshTokenRepository : JpaRepository<RefreshToken, UUID> {
}
