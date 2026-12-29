package com.devspace.fairshareapi.users.security

import com.devspace.fairshareapi.users.service.IdentitySyncService
import org.springframework.core.convert.converter.Converter
import org.springframework.security.authentication.AbstractAuthenticationToken
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken
import org.springframework.stereotype.Component

/**
 * Converts a validated Keycloak JWT into a Spring Security [JwtAuthenticationToken]
 * enriched with an internal [UserPrincipal].
 *
 * On every request, this converter:
 * 1. Delegates to [IdentitySyncService] to resolve (or JIT-provision) the internal user, unless
 *    [KnownTokens] remembers who the token belongs to.
 * 2. Puts the user's id and email in a [UserPrincipal] and attaches it to the token's `details`,
 *    making the internal user ID available to downstream services via
 *    [org.springframework.security.core.context.SecurityContextHolder].
 */
@Component
class InternalJwtAuthenticationConverter(
    private val identitySyncService: IdentitySyncService,
    private val knownTokens: KnownTokens,
) : Converter<Jwt, AbstractAuthenticationToken> {
    override fun convert(jwt: Jwt): AbstractAuthenticationToken {
        val principal =
            knownTokens.personOf(jwt.tokenValue) {
                val user = identitySyncService.syncUser(jwt)
                UserPrincipal(user.id, user.email)
            }
        return JwtAuthenticationToken(jwt, principal.authorities, principal.username).apply {
            details = principal
        }
    }
}
