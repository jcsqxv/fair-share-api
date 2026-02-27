package com.devspace.fairshareapi.features.groups.dto

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

data class JoinByCodeRequest(
    @field:NotBlank
    @field:Size(min = 6, max = 6)
    val code: String
)
