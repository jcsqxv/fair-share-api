package com.devspace.fairshareapi.features.account.dto

import com.devspace.fairshareapi.core.validation.Password
import jakarta.validation.constraints.NotBlank

data class SetPasswordRequest(
    @field:NotBlank
    @field:Password
    val password: String,
)
