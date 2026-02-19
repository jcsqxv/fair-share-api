package com.devspace.fairshareapi.core.security

import java.util.UUID

data class TokenPair(
    val accessToken: String,
    val refreshToken: String,
    val jti: UUID,
    val expiresIn: Long
)
