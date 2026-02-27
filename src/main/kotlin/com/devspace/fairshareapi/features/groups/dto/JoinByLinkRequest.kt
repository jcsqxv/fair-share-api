package com.devspace.fairshareapi.features.groups.dto

import jakarta.validation.constraints.NotBlank

data class JoinByLinkRequest(
    @field:NotBlank
    val token: String
)
