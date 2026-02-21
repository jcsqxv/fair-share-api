package com.devspace.fairshareapi.features.account.dto

import com.devspace.fairshareapi.features.account.domain.User
import java.util.*

data class UserSummaryDTO(
    val id: UUID,
    val displayName: String,
    val avatarUrl: String?
)

fun User.toSummaryDTO(): UserSummaryDTO {
    return UserSummaryDTO(
        id = this.id!!,
        displayName = this.displayName,
        avatarUrl = this.avatarUrl
    )
}

