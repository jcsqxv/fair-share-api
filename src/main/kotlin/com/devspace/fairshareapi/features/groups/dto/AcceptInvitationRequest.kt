package com.devspace.fairshareapi.features.groups.dto

import jakarta.validation.constraints.NotBlank

data class AcceptInvitationRequest(
    @field:NotBlank
    val token: String
)
