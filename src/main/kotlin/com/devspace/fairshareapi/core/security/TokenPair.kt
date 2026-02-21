package com.devspace.fairshareapi.core.security

import java.util.*

data class TokenPair(
    val accessToken: String,
    val refreshToken: String,
    val jti: UUID,
    val accessExpiresIn: Long,
    val refreshExpiresIn: Long
)
