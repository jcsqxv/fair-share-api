package com.devspace.fairshareapi.features.auth.dto

import com.devspace.fairshareapi.features.account.dto.UserSummaryDTO

data class AuthResponse(
    val accessToken: String,
    val refreshToken: String,
    val expiresIn: Long,
    val user: UserSummaryDTO?
)
