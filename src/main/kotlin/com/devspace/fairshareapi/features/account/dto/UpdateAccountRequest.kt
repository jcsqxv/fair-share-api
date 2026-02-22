package com.devspace.fairshareapi.features.account.dto

import jakarta.validation.constraints.Size

data class UpdateAccountRequest(
    @field:Size(min = 3, max = 60)
    val displayName: String?,

    val avatarUrl: String?,

    @field:Size(min = 3, max = 3)
    val defaultCurrency: String?
)
