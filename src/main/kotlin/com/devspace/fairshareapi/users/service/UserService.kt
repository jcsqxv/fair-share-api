package com.devspace.fairshareapi.users.service

import com.devspace.fairshareapi.currencies.service.ExchangeRateService
import com.devspace.fairshareapi.groups.service.GroupLimits
import com.devspace.fairshareapi.shared.exception.BadRequestException
import com.devspace.fairshareapi.shared.exception.UnauthorizedException
import com.devspace.fairshareapi.shared.security.CurrentUserProvider
import com.devspace.fairshareapi.shared.storage.ImageKind
import com.devspace.fairshareapi.shared.storage.ImageUploads
import com.devspace.fairshareapi.shared.storage.ImageUrls
import com.devspace.fairshareapi.users.domain.User
import com.devspace.fairshareapi.users.dto.UpdateAccountRequest
import com.devspace.fairshareapi.users.dto.UserDetailDTO
import com.devspace.fairshareapi.users.repository.PhoneNumberRepository
import com.devspace.fairshareapi.users.repository.UserRepository
import com.devspace.fairshareapi.users.repository.UserSeenRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.multipart.MultipartFile
import java.util.UUID

@Service
class UserService(
    private val userRepository: UserRepository,
    private val exchangeRateService: ExchangeRateService,
    private val currentUserProvider: CurrentUserProvider,
    private val imageUrls: ImageUrls,
    private val imageUploads: ImageUploads,
    private val userSeenRepository: UserSeenRepository,
    private val phoneNumberRepository: PhoneNumberRepository,
    private val groupLimits: GroupLimits,
) {
    private val logger = LoggerFactory.getLogger(this::class.java)

    fun getAuthenticatedUserWithIdentities(): User {
        val authenticatedUserId = currentUserProvider.getAuthenticatedUserId() ?: throw UnauthorizedException()
        return userRepository.findByIdWithIdentities(authenticatedUserId) ?: throw UnauthorizedException()
    }

    fun getAuthenticatedUser(): User {
        val authenticatedUserId = currentUserProvider.getAuthenticatedUserId() ?: throw UnauthorizedException()
        return userRepository.findById(authenticatedUserId).orElseThrow { UnauthorizedException() }
    }

    /** The caller, whose account stays locked until the transaction ends, so changes to it are made one at a time. */
    internal fun internalLockAuthenticatedUser(): User {
        val userId = getAuthenticatedUserId()
        if (!userSeenRepository.lockAccount(userId)) throw UnauthorizedException()
        return userRepository.findByIdWithIdentities(userId) ?: throw UnauthorizedException()
    }

    /**
     * Holds [userId]'s account like [internalLockAuthenticatedUser] does, for changes made to it by someone else.
     * A deleted account is passed over: nothing of it is left to change.
     */
    internal fun internalLockAccount(userId: UUID) {
        userSeenRepository.lockAccount(userId)
    }

    fun getAuthenticatedUserId(): UUID = currentUserProvider.getAuthenticatedUserId() ?: throw UnauthorizedException()

    @Transactional(readOnly = true)
    fun getAccountDetails(): UserDetailDTO = accountDetails(getAuthenticatedUserWithIdentities())

    /** Marking a name again changes nothing, even when the list is full. */
    @Transactional
    fun markSeen(name: String) {
        if (!SEEN_NAME.matches(name)) {
            throw BadRequestException(
                "INVALID_SEEN_NAME",
                "A name has 1 to 40 characters: lowercase letters a to z, digits and hyphens.",
            )
        }
        val userId = getAuthenticatedUserId()
        if (!userSeenRepository.lockAccount(userId)) throw UnauthorizedException()
        // Counted after adding: throwing rolls the new name back
        if (userSeenRepository.add(userId, name) && userSeenRepository.count(userId) > MAX_SEEN) {
            throw BadRequestException("SEEN_LIMIT_REACHED", "An account can have at most $MAX_SEEN names marked as seen.")
        }
    }

    @Transactional
    fun updateAccount(request: UpdateAccountRequest): UserDetailDTO {
        val user = internalLockAuthenticatedUser()

        val hasUpdates =
            listOf(
                request.displayName,
                request.defaultCurrency,
                request.activityEmails,
                request.reminderEmails,
                request.phoneNumber,
            ).any { it != null }
        if (!hasUpdates) return accountDetails(user)

        var profileUpdated = false
        user.apply {
            request.displayName?.let {
                displayName = it.trim()
                profileUpdated = true
            }
            request.defaultCurrency?.let {
                val normalizedCurrencyCode = it.trim().uppercase()
                exchangeRateService.validateCurrencyCode(normalizedCurrencyCode)
                defaultCurrency = normalizedCurrencyCode
            }
            request.activityEmails?.let { activityEmails = it }
            request.reminderEmails?.let { reminderEmails = it }
            request.phoneNumber?.let {
                phoneNumber = it.replace(SPACES_AND_HYPHENS, "").ifEmpty { null }
                if (phoneNumber == null) phoneNumberRepository.hideEverywhere(id)
            }
        }

        if (profileUpdated) {
            user.profileLastUpdatedBy = "USER"
        }

        return accountDetails(userRepository.save(user))
    }

    /**
     * Uploads first, then saves the key in a short transaction, so no database connection waits on
     * storage. If the save fails, the new image is removed; the old one goes only once the new key is saved.
     */
    fun uploadAvatar(file: MultipartFile): UserDetailDTO {
        val userId = getAuthenticatedUserId()
        return imageUploads.replace(file, ImageKind.AVATAR, userId) { newKey ->
            val user = userRepository.findByIdForUpdate(userId) ?: throw UnauthorizedException()
            val previous = user.avatarKey
            user.avatarKey = newKey
            previous to accountDetails(userRepository.saveAndFlush(user))
        }
    }

    /** Removes the uploaded avatar; the sign-in provider's picture, if any, is shown again. */
    fun deleteAvatar() {
        val userId = getAuthenticatedUserId()
        imageUploads.remove {
            val user = userRepository.findByIdForUpdate(userId) ?: throw UnauthorizedException()
            val previous = user.avatarKey
            user.avatarKey = null
            userRepository.saveAndFlush(user)
            previous
        }
    }

    private fun accountDetails(user: User): UserDetailDTO =
        UserDetailDTO(
            user,
            user.externalIdentities.map { it.providerName }.toSet(),
            imageUrls.avatar(user),
            userSeenRepository.findNames(user.id),
            phoneNumberRepository.findGroupsShownIn(user.id),
            groupLimits.groupLimit,
        )

    private companion object {
        val SEEN_NAME = Regex("[a-z0-9-]{1,40}")
        val SPACES_AND_HYPHENS = Regex("[ -]")
        const val MAX_SEEN = 50
    }
}
