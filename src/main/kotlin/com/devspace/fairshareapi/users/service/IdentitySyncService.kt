package com.devspace.fairshareapi.users.service

import com.devspace.fairshareapi.notifications.service.SecurityEmails
import com.devspace.fairshareapi.shared.validation.Text
import com.devspace.fairshareapi.users.domain.ExternalIdentity
import com.devspace.fairshareapi.users.domain.User
import com.devspace.fairshareapi.users.repository.ExternalIdentityRepository
import com.devspace.fairshareapi.users.repository.UserRepository
import org.hibernate.JDBCException
import org.hibernate.exception.ConstraintViolationException
import org.hibernate.exception.ConstraintViolationException.ConstraintKind
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

/**
 * Bridges external IdP identities (Keycloak, Auth0, etc.) with internal user records.
 *
 * On every authenticated request, this service:
 * 1. Resolves the JWT's `iss` + `sub` claims to a local [User] via [ExternalIdentity]. Someone who
 *    signs in another way for the first time, such as with Google, has the same `sub`: it is the same person.
 * 2. If no mapping exists, links the identity to the local user with the same email,
 *    or JIT-provisions a new user. Both require a verified email (`email_verified: true`);
 *    otherwise anyone who registers an address at the IdP could take over, or squat on,
 *    the matching local account.
 * 3. Synchronizes profile attributes (email, name, avatar) from the JWT to the local record.
 *    The stored email is only replaced by a verified one.
 */
@Service
class IdentitySyncService(
    private val userRepository: UserRepository,
    @Value("\${app.security.provider-name:keycloak}") private val defaultProviderName: String,
    private val externalIdentityRepository: ExternalIdentityRepository,
    private val deletedIdentities: DeletedIdentities,
    private val transactionTemplate: TransactionTemplate,
    private val securityEmails: SecurityEmails,
) {
    private val logger = LoggerFactory.getLogger(IdentitySyncService::class.java)

    /**
     * Resolves an external JWT to an internal [User], provisioning one if necessary,
     * and synchronizes profile data from the token claims.
     *
     * The app sends several requests at once after a first sign-in, and each may find no user and
     * try to create it. The database lets one through; the others start again and find that one.
     * A failed insert ends its transaction, so each attempt runs in its own, with every check repeated.
     */
    fun syncUser(jwt: Jwt): User {
        var attempt = 1
        while (true) {
            try {
                return transactionTemplate.execute { resolveUser(jwt) }
            } catch (ex: DataIntegrityViolationException) {
                val violation = ex.cause as? ConstraintViolationException
                if (violation?.kind != ConstraintKind.UNIQUE || attempt == MAX_ATTEMPTS) {
                    // Not the exception itself: Postgres puts the email in its message
                    logger.error(
                        "Could not save the user of a token, constraint={}, sqlState={}, attempt={}",
                        violation?.constraintName,
                        (ex.cause as? JDBCException)?.sqlState,
                        attempt,
                    )
                    throw ex
                }
                logger.debug("Another request created the same user or identity first, trying again")
                attempt++
            }
        }
    }

    private fun resolveUser(jwt: Jwt): User {
        // Without `sub` there is no identity to look up or link; reject with 401.
        val externalSubject =
            jwt.subject ?: throw InvalidBearerTokenException("Token has no subject")
        val actualProvider =
            jwt.getClaimAsString("identity_provider")
                ?: jwt.getClaimAsString("idp")
                ?: defaultProviderName

        val existingIdentity =
            externalIdentityRepository
                .findByProviderNameAndExternalSubject(actualProvider, externalSubject)

        val profile = extractProfile(jwt)
        // By `sub` and not by email, which may have changed since: a new account would hide all their groups
        val knownUser =
            existingIdentity?.user
                ?: externalIdentityRepository.findFirstByExternalSubject(externalSubject)?.user?.also {
                    it.addExternalIdentity(
                        ExternalIdentity(user = it, providerName = actualProvider, externalSubject = externalSubject),
                    )
                }

        return if (knownUser != null) {
            syncProfile(knownUser, profile, actualProvider)
        } else {
            // A token from before the account was deleted; a later sign-in starts afresh
            if (deletedIdentities.isRevoked(actualProvider, externalSubject, jwt.issuedAt)) {
                logger.warn("Rejected a token issued before its account was deleted, provider={}", actualProvider)
                throw InvalidBearerTokenException("This account was deleted")
            }
            if (!profile.emailVerified) {
                logger.warn(
                    "Rejected unknown identity from provider={}: email is not verified",
                    actualProvider,
                )
                throw InvalidBearerTokenException("Email address must be verified")
            }

            val localUser = userRepository.findByEmail(profile.email)

            if (localUser != null) {
                val identity =
                    ExternalIdentity(
                        user = localUser,
                        providerName = actualProvider,
                        externalSubject = externalSubject,
                    )
                localUser.addExternalIdentity(identity)
                // Also update profile in case name/avatar changed during linking
                syncProfile(localUser, profile, actualProvider)
            } else {
                provisionUser(profile, actualProvider, externalSubject)
            }
        }
    }

    /**
     * JIT-provisions a new internal user from JWT claims and creates the
     * [ExternalIdentity] link for future lookups.
     */
    private fun provisionUser(
        profile: JwtProfile,
        providerName: String,
        externalSubject: String,
    ): User {
        val user =
            User(
                email = profile.email,
                displayName = profile.displayName,
                providerAvatarUrl = profile.avatarUrl,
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
        // Insert now, so the line below is only logged for a user that was really created
        userRepository.flush()

        logger.info("JIT-provisioned user id={} from provider={}", savedUser.id, providerName)
        return savedUser
    }

    /**
     * Synchronizes mutable profile fields from the JWT to the local user record.
     * Only writes to the database if at least one field has actually changed.
     */
    private fun syncProfile(
        user: User,
        profile: JwtProfile,
        providerName: String,
    ): User {
        var dirty = false

        if (profile.emailVerified && profile.email != user.email && !isOlderThanEmail(user, profile)) {
            // Another account already has it: keep this one's, rather than fail every request
            if (userRepository.findByEmail(profile.email)?.let { it.id != user.id } == true) {
                logger.warn("Kept the email of user id={}: the token's email belongs to another account", user.id)
            } else {
                replaceEmail(user, profile)
            }
        }

        if (user.profileLastUpdatedBy != "USER" && profile.displayName != user.displayName) {
            user.displayName = profile.displayName
            user.profileLastUpdatedBy = providerName
            dirty = true
        }

        // The provider's picture has its own column, so it never overwrites an upload and is always current
        val pictureChanged = profile.avatarUrl != null && profile.avatarUrl != user.providerAvatarUrl
        if (pictureChanged) {
            user.providerAvatarUrl = profile.avatarUrl
        }

        if (dirty || pictureChanged) {
            val saved = userRepository.save(user)
            logger.debug("Synced profile for user id={} from provider={}", saved.id, providerName)
            return saved
        }

        return user
    }

    /** A token from before the email changed, such as another device's, still has the old one. */
    private fun isOlderThanEmail(
        user: User,
        profile: JwtProfile,
    ): Boolean = user.emailFromTokenAt?.let { profile.issuedAt == null || profile.issuedAt <= it } ?: false

    /** The app sends several requests with a new token at once: only the one that replaces the email tells the old address. */
    private fun replaceEmail(
        user: User,
        profile: JwtProfile,
    ) {
        val previous = user.email
        val issuedAt = profile.issuedAt ?: Instant.now()
        if (userRepository.replaceEmail(user.id, previous, profile.email, issuedAt) == 0) return
        user.email = profile.email
        user.emailFromTokenAt = issuedAt
        // Written in another case, it is still the same address
        if (!previous.equals(profile.email, ignoreCase = true)) securityEmails.emailChanged(user.id, previous)
        logger.info("Took over a new email for user id={}", user.id)
    }

    /** An account needs an email it can store; a token without one is refused like any other bad token. */
    private fun extractEmail(jwt: Jwt): String =
        jwt
            .getClaimAsString("email")
            ?.lowercase()
            ?.trim()
            ?.takeIf { it.isNotEmpty() && Text.isSingleLine(it) }
            ?: throw InvalidBearerTokenException("Token has no usable email address")

    private fun extractDisplayName(
        jwt: Jwt,
        email: String,
    ): String =
        // Shown to others on one line, and Postgres can't store a NUL
        (
            jwt.getClaimAsString("name")
                ?: jwt.getClaimAsString("preferred_username")
                ?: jwt.getClaimAsString("given_name")?.let { givenName ->
                    jwt.getClaimAsString("family_name")?.let { "$givenName $it" } ?: givenName
                }
        )?.let(Text::oneLine)?.ifBlank { null }
            ?: email.substringBefore('@')

    private fun extractProfile(jwt: Jwt): JwtProfile {
        val email = extractEmail(jwt)
        return JwtProfile(
            email = email,
            displayName = extractDisplayName(jwt, email),
            avatarUrl = jwt.getClaimAsString("picture")?.takeIf(::isHttpsLink),
            emailVerified = isEmailVerified(jwt),
            issuedAt = jwt.issuedAt,
        )
    }

    /** A provider picture is shown to other members, so only a plain https link of a sane length is kept. */
    private fun isHttpsLink(value: String): Boolean =
        value.length <= MAX_PICTURE_URL_LENGTH &&
            runCatching { java.net.URI(value) }
                .getOrNull()
                ?.let { it.scheme.equals("https", ignoreCase = true) && !it.host.isNullOrBlank() } == true

    /** Only a JSON boolean `true` counts; a missing or malformed claim is unverified. */
    private fun isEmailVerified(jwt: Jwt): Boolean = jwt.getClaim<Any>("email_verified") == true

    private data class JwtProfile(
        val email: String,
        val displayName: String,
        val avatarUrl: String?,
        val emailVerified: Boolean,
        val issuedAt: Instant?,
    )

    private companion object {
        const val MAX_PICTURE_URL_LENGTH = 512

        // Two logins of one new person can lose twice: first creating the user, then linking their identity
        const val MAX_ATTEMPTS = 3
    }
}
