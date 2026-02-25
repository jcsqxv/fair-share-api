package com.devspace.fairshareapi.core.security

import org.springframework.security.authentication.AnonymousAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.stereotype.Component
import java.util.*

@Component
class CurrentUserProvider {

    fun getAuthenticatedUserId(): UUID? {
        return SecurityContextHolder.getContext().authentication?.principal as? UUID
    }

    fun isAuthenticated(): Boolean {
        val authentication = SecurityContextHolder.getContext().authentication
        return authentication != null &&
                authentication.isAuthenticated &&
                authentication !is AnonymousAuthenticationToken
    }
}
