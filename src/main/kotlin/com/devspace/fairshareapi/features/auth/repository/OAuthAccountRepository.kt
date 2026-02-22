package com.devspace.fairshareapi.features.auth.repository

import com.devspace.fairshareapi.features.auth.domain.OAuthAccount
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import java.util.*

interface OAuthAccountRepository : JpaRepository<OAuthAccount, UUID> {

    @Query(
        """
        SELECT oa FROM OAuthAccount oa WHERE oa.provider = :provider AND oa.providerUserId = :providerUserId
        """
    )
    fun getByProviderDetails(provider: String, providerUserId: String): OAuthAccount?
}
