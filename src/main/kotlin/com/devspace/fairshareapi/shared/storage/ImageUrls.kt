package com.devspace.fairshareapi.shared.storage

import com.devspace.fairshareapi.users.domain.User
import org.springframework.stereotype.Component

/**
 * Turns stored image keys into links for responses. A presigned link expires, so one is made for every
 * response instead of being stored; signing is done locally and calls nothing.
 */
@Component
class ImageUrls(
    private val storageService: StorageService,
) {
    fun presigned(key: String?): String? = key?.let(storageService::generatePresignedUrl)

    /** The user's uploaded avatar, or else the sign-in provider's picture. */
    fun avatar(user: User): String? = avatar(user.avatarKey, user.providerAvatarUrl)

    fun avatar(
        avatarKey: String?,
        providerAvatarUrl: String?,
    ): String? = presigned(avatarKey) ?: providerAvatarUrl
}
