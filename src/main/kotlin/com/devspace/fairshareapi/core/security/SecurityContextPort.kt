package com.devspace.fairshareapi.core.security

import java.util.*

interface SecurityContextPort {
    fun getAuthenticatedUserId(): UUID?
}
