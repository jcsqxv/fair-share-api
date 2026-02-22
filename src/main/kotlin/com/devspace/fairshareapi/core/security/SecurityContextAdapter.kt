package com.devspace.fairshareapi.core.security

import org.springframework.stereotype.Component
import java.util.*

@Component
class SecurityContextAdapter : SecurityContextPort {
    override fun getAuthenticatedUserId(): UUID? {
        return SecurityUtils.getAuthenticatedUserId()
    }
}
