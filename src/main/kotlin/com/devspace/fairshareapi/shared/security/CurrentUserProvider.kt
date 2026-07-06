package com.devspace.fairshareapi.shared.security

import com.devspace.fairshareapi.users.security.UserPrincipal
import org.springframework.security.authentication.AnonymousAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.stereotype.Component
import java.util.*

@Component
class CurrentUserProvider {

    /**
     * Extracts the internal user ID from the authenticated [UserPrincipal]
     * stored on the [org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken.details].
     *
     * Returns `null` if the request is unauthenticated or the principal is not available.
     */
    fun getAuthenticatedUserId(): UUID? {
        val authentication = SecurityContextHolder.getContext().authentication ?: return null
        val principal = authentication.details as? UserPrincipal ?: return null
        return principal.getUserId()
    }

    fun isAuthenticated(): Boolean {
        val authentication = SecurityContextHolder.getContext().authentication
        return authentication != null &&
                authentication.isAuthenticated &&
                authentication !is AnonymousAuthenticationToken
    }
}
