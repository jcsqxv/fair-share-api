package com.devspace.fairshareapi.users.dto

import com.devspace.fairshareapi.shared.validation.SingleLine
import com.devspace.fairshareapi.users.domain.User
import jakarta.validation.constraints.Size
import java.time.Instant
import java.util.UUID

data class UserDetailDTO(
    val id: UUID,
    val email: String,
    val displayName: String,
    val avatarUrl: String?,
    val defaultCurrency: String,
    val createdAt: Instant,
    val linkedProviders: Set<String>,
    val activityEmails: Boolean = true,
    val reminderEmails: Boolean = true,
    /** What the person has been shown, sorted. Only ever sent to the person themself. */
    val seen: List<String> = emptyList(),
) {
    constructor(user: User, linkedProviders: Set<String>?, avatarUrl: String?, seen: List<String>) : this(
        id = user.id,
        email = user.email,
        displayName = user.displayName,
        avatarUrl = avatarUrl,
        defaultCurrency = user.defaultCurrency,
        createdAt = user.createdAt,
        linkedProviders = linkedProviders ?: emptySet(),
        activityEmails = user.activityEmails,
        reminderEmails = user.reminderEmails,
        seen = seen,
    )
}

data class UserSummaryDTO(
    val id: UUID,
    val displayName: String,
    val avatarUrl: String?,
) {
    constructor(user: User, avatarUrl: String?) : this(
        id = user.id,
        displayName = user.displayName,
        avatarUrl = avatarUrl,
    )
}

data class UpdateAccountRequest(
    @field:SingleLine
    @field:Size(min = 3, max = 60)
    val displayName: String?,
    @field:Size(min = 3, max = 3)
    val defaultCurrency: String?,
    val activityEmails: Boolean? = null,
    val reminderEmails: Boolean? = null,
)
