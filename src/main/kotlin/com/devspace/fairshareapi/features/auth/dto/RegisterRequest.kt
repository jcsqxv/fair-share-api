package com.devspace.fairshareapi.features.auth.dto

import com.devspace.fairshareapi.core.validation.Password
import jakarta.validation.constraints.Email
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

data class RegisterRequest(
    @field:Email
    @field:NotBlank
    val email: String,

    @field:NotBlank
    @field:Password
    val password: String,

    @field:NotBlank
    @field:Size(min = 3, max = 60)
    val displayName: String
)
