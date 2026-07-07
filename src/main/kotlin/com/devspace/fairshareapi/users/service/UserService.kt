package com.devspace.fairshareapi.users.service

import com.devspace.fairshareapi.currencies.service.ExchangeRateService
import com.devspace.fairshareapi.shared.exception.UnauthorizedException
import com.devspace.fairshareapi.shared.security.CurrentUserProvider
import com.devspace.fairshareapi.users.domain.User
import com.devspace.fairshareapi.users.dto.UpdateAccountRequest
import com.devspace.fairshareapi.users.dto.UserDetailDTO
import com.devspace.fairshareapi.users.repository.UserRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@Service
class UserService(
    private val userRepository: UserRepository,
    private val exchangeRateService: ExchangeRateService,
    private val currentUserProvider: CurrentUserProvider,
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
        return UserDetailDTO(user, providers)
    }

    @Transactional
    fun updateAccount(request: UpdateAccountRequest): UserDetailDTO {
        val user = getAuthenticatedUserWithIdentities()

        val hasUpdates = listOf(request.displayName, request.avatarUrl, request.defaultCurrency).any { it != null }
        if (!hasUpdates) {
            val providers = user.externalIdentities.map { it.providerName }.toSet()
            return UserDetailDTO(user, providers)
        }

        var profileUpdated = false
        user.apply {
            request.displayName?.let {
                displayName = it.trim()
                profileUpdated = true
            }
            request.avatarUrl?.let {
                avatarUrl = it.trim()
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
        return UserDetailDTO(updatedUser, providers)
    }
}
