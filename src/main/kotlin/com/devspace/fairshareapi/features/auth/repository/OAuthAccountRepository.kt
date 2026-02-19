package com.devspace.fairshareapi.features.auth.repository

import com.devspace.fairshareapi.features.auth.domain.OAuthAccount
import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

interface OAuthAccountRepository : JpaRepository<OAuthAccount, UUID> {
}
