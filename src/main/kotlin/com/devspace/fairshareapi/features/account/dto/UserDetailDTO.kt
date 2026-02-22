package com.devspace.fairshareapi.features.account.dto

import com.devspace.fairshareapi.features.account.domain.User
import java.time.Instant
import java.util.*

data class UserDetailDTO(
    val id: UUID,
    val email: String,
    val displayName: String,
    val avatarUrl: String?,
    val defaultCurrency: String,
    val createdAt: Instant,
    val linkedProviders: Set<String>
) {
    constructor(user: User, linkedProviders: Set<String>?) : this(
        id = user.id!!,
        email = user.email,
        displayName = user.displayName,
        avatarUrl = user.avatarUrl,
        defaultCurrency = user.defaultCurrency,
        createdAt = user.createdAt!!,
        linkedProviders = linkedProviders ?: emptySet()
    )
}
