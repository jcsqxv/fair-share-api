package com.devspace.fairshareapi.features.account.dto

import com.devspace.fairshareapi.features.account.domain.User
import java.util.*

data class UserSummaryDTO(
    val id: UUID,
    val displayName: String,
    val avatarUrl: String?
) {
    constructor(user: User) : this(
        id = user.id!!,
        displayName = user.displayName,
        avatarUrl = user.avatarUrl
    )
}
