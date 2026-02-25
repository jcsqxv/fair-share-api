package com.devspace.fairshareapi.features.groups.dto

import jakarta.validation.constraints.Email
import jakarta.validation.constraints.NotBlank

data class InviteMemberRequest(
    @field:Email
    @field:NotBlank
    val email: String
)
