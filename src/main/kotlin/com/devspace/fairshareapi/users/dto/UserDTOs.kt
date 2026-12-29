package com.devspace.fairshareapi.users.dto

import com.devspace.fairshareapi.shared.validation.SingleLine
import com.devspace.fairshareapi.users.domain.User
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.Pattern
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
    @field:Schema(description = "`+` and 7 to 15 digits. Null when there is none.")
    val phoneNumber: String? = null,
    @field:Schema(description = "The groups whose active members see the phone number, by name.")
    val phoneNumberShownIn: List<PhoneNumberGroupDTO> = emptyList(),
    @field:Schema(description = "The most groups a person can be in. Null means no limit. Archived groups don't count.")
    val groupLimit: Int? = null,
) {
    constructor(
        user: User,
        linkedProviders: Set<String>?,
        avatarUrl: String?,
        seen: List<String>,
        phoneNumberShownIn: List<PhoneNumberGroupDTO>,
        groupLimit: Int?,
    ) : this(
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
        phoneNumber = user.phoneNumber,
        phoneNumberShownIn = phoneNumberShownIn,
        groupLimit = groupLimit,
    )
}

/** The account is deleted; this says whether the sign-in is as well. */
data class AccountDeletionDTO(
    @field:Schema(
        description =
            "Whether the email, password and sessions the person signs in with are deleted too. False when Keycloak couldn't " +
                "be reached or refused: the account is deleted, and the person can delete their sign-in on Keycloak's page.",
    )
    val signInDeleted: Boolean,
)

/** A group where the caller shows their phone number. */
data class PhoneNumberGroupDTO(
    val id: UUID,
    val name: String,
)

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
    @field:Schema(
        description =
            "In international form: `+`, then 7 to 15 digits, the first not 0. Spaces and hyphens are allowed and not kept. " +
                "An empty text removes the number, which hides it in every group. Null, or leaving it out, changes nothing.",
        example = "+233 24 123 4567",
    )
    @field:Size(max = 40)
    @field:Pattern(regexp = PHONE_NUMBER, message = "Enter the number with its country code, such as +233 24 123 4567.")
    val phoneNumber: String? = null,
)

// Nothing but spaces removes the number, as empty text does for other optional fields
private const val PHONE_NUMBER = " *| *\\+[ -]*[1-9]([ -]*[0-9]){6,14}[ -]*"
