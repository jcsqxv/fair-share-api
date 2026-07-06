package com.devspace.fairshareapi.users.service

import com.devspace.fairshareapi.users.domain.ExternalIdentity
import com.devspace.fairshareapi.users.domain.User
import com.devspace.fairshareapi.users.repository.ExternalIdentityRepository
import com.devspace.fairshareapi.users.repository.UserRepository
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * Bridges external IdP identities (Keycloak, Auth0, etc.) with internal user records.
 *
 * On every authenticated request, this service:
 * 1. Resolves the JWT's `iss` + `sub` claims to a local [User] via [ExternalIdentity].
 * 2. If no mapping exists, JIT-provisions a new user and links the external identity.
 * 3. Synchronizes profile attributes (email, name, avatar) from the JWT to the local record.
 */
@Service
class IdentitySyncService(
    private val userRepository: UserRepository,
    @Value("\${app.security.provider-name:keycloak}") private val defaultProviderName: String,
    private val externalIdentityRepository: ExternalIdentityRepository,
) {
    private val logger = LoggerFactory.getLogger(IdentitySyncService::class.java)

    /**
     * Resolves an external JWT to an internal [User], provisioning one if necessary,
     * and synchronizes profile data from the token claims.
     */
    @Transactional
    fun syncUser(jwt: Jwt): User {
        val externalSubject = jwt.subject
        val actualProvider =
            jwt.getClaimAsString("identity_provider")
                ?: jwt.getClaimAsString("idp")
                ?: defaultProviderName

        val existingIdentity =
            externalIdentityRepository
                .findByProviderNameAndExternalSubject(actualProvider, externalSubject)

        return if (existingIdentity != null) {
            syncProfile(existingIdentity.user, jwt, actualProvider)
        } else {
            val normalizedEmail = extractEmail(jwt)
            val localUser = userRepository.findByEmail(normalizedEmail)

            if (localUser != null) {
                val identity =
                    ExternalIdentity(
                        user = localUser,
                        providerName = actualProvider,
                        externalSubject = externalSubject,
                    )
                localUser.addExternalIdentity(identity)
                // Also update profile in case name/avatar changed during linking
                syncProfile(localUser, jwt, actualProvider)
            } else {
                provisionUser(jwt, actualProvider, externalSubject)
            }
        }
    }

    /**
     * JIT-provisions a new internal user from JWT claims and creates the
     * [ExternalIdentity] link for future lookups.
     */
    private fun provisionUser(
        jwt: Jwt,
        providerName: String,
        externalSubject: String,
    ): User {
        val email = extractEmail(jwt)
        val displayName = extractDisplayName(jwt, email)
        val avatarUrl = jwt.getClaimAsString("picture")

        val user =
            User(
                email = email,
                displayName = displayName,
                avatarUrl = avatarUrl,
                profileLastUpdatedBy = providerName,
            )

        val identity =
            ExternalIdentity(
                user = user,
                providerName = providerName,
                externalSubject = externalSubject,
            )

        user.addExternalIdentity(identity)
        val savedUser = userRepository.save(user)

        logger.info("JIT-provisioned user id={} from provider={}", savedUser.id, providerName)
        return savedUser
    }

    /**
     * Synchronizes mutable profile fields from the JWT to the local user record.
     * Only writes to the database if at least one field has actually changed.
     */
    private fun syncProfile(
        user: User,
        jwt: Jwt,
        providerName: String,
    ): User {
        val tokenEmail = extractEmail(jwt)
        val tokenDisplayName = extractDisplayName(jwt, tokenEmail)
        val tokenAvatarUrl = jwt.getClaimAsString("picture")

        var dirty = false

        if (tokenEmail != user.email) {
            user.email = tokenEmail
            dirty = true
        }

        if (user.profileLastUpdatedBy != "USER") {
            if (tokenDisplayName != user.displayName) {
                user.displayName = tokenDisplayName
                dirty = true
            }
            if (tokenAvatarUrl != null && tokenAvatarUrl != user.avatarUrl) {
                user.avatarUrl = tokenAvatarUrl
                dirty = true
            }
        }

        if (dirty) {
            user.profileLastUpdatedBy = providerName
            val saved = userRepository.save(user)
            logger.debug("Synced profile for user id={} from provider={}", saved.id, providerName)
            return saved
        }

        return user
    }

    private fun extractEmail(jwt: Jwt): String =
        jwt.getClaimAsString("email")?.lowercase()?.trim()
            ?: throw IllegalStateException("JWT from issuer=${jwt.issuer} is missing the 'email' claim")

    private fun extractDisplayName(
        jwt: Jwt,
        email: String,
    ): String =
        jwt.getClaimAsString("name")
            ?: jwt.getClaimAsString("preferred_username")
            ?: jwt.getClaimAsString("given_name")?.let { givenName ->
                jwt.getClaimAsString("family_name")?.let { "$givenName $it" } ?: givenName
            }
            ?: email.substringBefore('@')
}
