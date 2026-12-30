package com.devspace.fairshareapi.users.repository

import com.devspace.fairshareapi.users.domain.ExternalIdentity
import org.springframework.data.jpa.repository.EntityGraph
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.stereotype.Repository
import java.util.UUID

@Repository
interface ExternalIdentityRepository : JpaRepository<ExternalIdentity, UUID> {
    @EntityGraph(attributePaths = ["user"])
    fun findByProviderNameAndExternalSubject(
        providerName: String,
        externalSubject: String,
    ): ExternalIdentity?

    @EntityGraph(attributePaths = ["user"])
    fun findFirstByExternalSubject(externalSubject: String): ExternalIdentity?
}
