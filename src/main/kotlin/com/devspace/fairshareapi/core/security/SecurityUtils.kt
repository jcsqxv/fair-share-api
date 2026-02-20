package com.devspace.fairshareapi.core.security

import org.springframework.security.core.context.SecurityContextHolder
import java.util.*

class SecurityUtils {
    companion object {
        fun getAuthenticatedUserId(): UUID? {
            return SecurityContextHolder.getContext().authentication?.principal as? UUID
        }
    }
}
