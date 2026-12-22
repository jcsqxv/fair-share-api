package com.devspace.fairshareapi.users.service

import com.devspace.fairshareapi.currencies.service.ExchangeRateService
import com.devspace.fairshareapi.shared.exception.UnauthorizedException
import com.devspace.fairshareapi.shared.security.CurrentUserProvider
import com.devspace.fairshareapi.shared.storage.ImageKind
import com.devspace.fairshareapi.shared.storage.ImageUrls
import com.devspace.fairshareapi.shared.storage.StorageService
import com.devspace.fairshareapi.users.domain.User
import com.devspace.fairshareapi.users.dto.UpdateAccountRequest
import com.devspace.fairshareapi.users.dto.UserDetailDTO
import com.devspace.fairshareapi.users.repository.UserRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.web.multipart.MultipartFile
import java.util.UUID

@Service
class UserService(
    private val userRepository: UserRepository,
    private val exchangeRateService: ExchangeRateService,
    private val currentUserProvider: CurrentUserProvider,
    private val storageService: StorageService,
    private val imageUrls: ImageUrls,
    private val transactionTemplate: TransactionTemplate,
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

    fun getAuthenticatedUserId(): UUID = currentUserProvider.getAuthenticatedUserId() ?: throw UnauthorizedException()

    @Transactional(readOnly = true)
    fun getAccountDetails(): UserDetailDTO {
        val user = getAuthenticatedUserWithIdentities()
        val providers = user.externalIdentities.map { it.providerName }.toSet()
        return UserDetailDTO(user, providers, imageUrls.avatar(user))
    }

    @Transactional
    fun updateAccount(request: UpdateAccountRequest): UserDetailDTO {
        val user = getAuthenticatedUserWithIdentities()

        val hasUpdates = listOf(request.displayName, request.defaultCurrency).any { it != null }
        if (!hasUpdates) {
            val providers = user.externalIdentities.map { it.providerName }.toSet()
            return UserDetailDTO(user, providers, imageUrls.avatar(user))
        }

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
        }

        if (profileUpdated) {
            user.profileLastUpdatedBy = "USER"
        }

        val updatedUser = userRepository.save(user)
        val providers = updatedUser.externalIdentities.map { it.providerName }.toSet()
        return UserDetailDTO(updatedUser, providers, imageUrls.avatar(updatedUser))
    }

    /**
     * Uploads first, then saves the key in a short transaction, so no database connection waits on
     * storage. If the save fails, the new image is removed; the old one goes only once the new key is saved.
     */
    fun uploadAvatar(file: MultipartFile): UserDetailDTO {
        val userId = getAuthenticatedUserId()
        val newKey = storageService.upload(file, ImageKind.AVATAR, userId)

        val (oldKey, account) =
            try {
                transactionTemplate.execute {
                    val user = userRepository.findByIdForUpdate(userId) ?: throw UnauthorizedException()
                    val previous = user.avatarKey
                    user.avatarKey = newKey
                    val saved = userRepository.saveAndFlush(user)
                    previous to accountDetails(saved)
                }!!
            } catch (ex: Exception) {
                deleteImageQuietly(newKey)
                throw ex
            }

        oldKey?.let(::deleteImageQuietly)
        return account
    }

    /** Removes the uploaded avatar; the sign-in provider's picture, if any, is shown again. */
    fun deleteAvatar() {
        val userId = getAuthenticatedUserId()
        val oldKey =
            transactionTemplate.execute {
                val user = userRepository.findByIdForUpdate(userId) ?: throw UnauthorizedException()
                val previous = user.avatarKey
                user.avatarKey = null
                userRepository.saveAndFlush(user)
                previous
            }
        oldKey?.let(::deleteImageQuietly)
    }

    private fun accountDetails(user: User): UserDetailDTO =
        UserDetailDTO(user, user.externalIdentities.map { it.providerName }.toSet(), imageUrls.avatar(user))

    /** A leftover image wastes storage but harms no one, so a failed delete never fails the request. */
    private fun deleteImageQuietly(key: String) {
        try {
            storageService.delete(key)
        } catch (ex: Exception) {
            logger.warn("Could not delete image {}: {}", key, ex.message)
        }
    }
}
