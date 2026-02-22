package com.devspace.fairshareapi.features.account.service

import com.devspace.fairshareapi.core.currency.service.ExchangeRateService
import com.devspace.fairshareapi.core.exception.BusinessRuleException
import com.devspace.fairshareapi.core.exception.UnauthorizedException
import com.devspace.fairshareapi.core.exception.UserAlreadyExistsException
import com.devspace.fairshareapi.core.exception.UserNotFoundException
import com.devspace.fairshareapi.core.security.CurrentUserProvider
import com.devspace.fairshareapi.features.account.domain.User
import com.devspace.fairshareapi.features.account.dto.ChangePasswordRequest
import com.devspace.fairshareapi.features.account.dto.SetPasswordRequest
import com.devspace.fairshareapi.features.account.dto.UpdateAccountRequest
import com.devspace.fairshareapi.features.account.dto.UserDetailDTO
import com.devspace.fairshareapi.features.account.repository.UserRepository
import com.devspace.fairshareapi.features.auth.service.RefreshTokenService
import org.slf4j.LoggerFactory
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.*

@Service
class UserService(
    private val userRepository: UserRepository,
    private val passwordEncoder: PasswordEncoder,
    private val exchangeRateService: ExchangeRateService,
    private val currentUserProvider: CurrentUserProvider,
    private val refreshTokenService: RefreshTokenService
) {
    private val logger = LoggerFactory.getLogger(this::class.java)

    @Transactional(readOnly = true)
    fun findByEmail(email: String): User? {
        return userRepository.findByEmail(email.lowercase().trim())
    }

    @Transactional(readOnly = true)
    fun findById(userId: UUID): User? {
        return userRepository.findById(userId).orElse(null)
    }

    @Transactional
    fun createUser(email: String, password: String, displayName: String): User {
        checkEmailUniqueness(email)
        val passwordHash = encodePassword(password)
        return userRepository.save(
            User(
                email = email.lowercase().trim(),
                displayName = displayName.trim(),
                passwordHash = passwordHash
            )
        )
    }

    @Transactional
    fun createOAuthUser(email: String, displayName: String?, avatarUrl: String?): User {
        checkEmailUniqueness(email)
        return userRepository.save(
            User(
                email = email.lowercase().trim(),
                displayName = displayName ?: email.substringBefore("@"),
                avatarUrl = avatarUrl
            )
        )
    }

    @Transactional(readOnly = true)
    fun getAccountDetails(): UserDetailDTO {
        val user = getAuthenticatedUser()
        val providers = userRepository.getOAuthProvidersByUserId(user.id!!)
        return UserDetailDTO(user, providers)
    }

    @Transactional
    fun updateAccount(request: UpdateAccountRequest): UserDetailDTO {
        val user = getAuthenticatedUser()

        val hasUpdates = listOf(request.displayName, request.avatarUrl, request.defaultCurrency).any { it != null }
        if (!hasUpdates) {
            val providers = userRepository.getOAuthProvidersByUserId(user.id!!)
            return UserDetailDTO(user, providers)
        }

        user.apply {
            request.displayName?.let { displayName = it.trim() }
            request.avatarUrl?.let { avatarUrl = it.trim() }
            request.defaultCurrency?.let {
                val normalizedCurrencyCode = it.trim().uppercase()
                validateCurrencyCode(normalizedCurrencyCode)
                defaultCurrency = normalizedCurrencyCode
            }
        }

        val updatedUser = userRepository.save(user)
        val providers = userRepository.getOAuthProvidersByUserId(user.id!!)
        return UserDetailDTO(updatedUser, providers)
    }

    @Transactional
    fun setPassword(request: SetPasswordRequest) {
        val user = getAuthenticatedUser()
        if (!isOAuthOnlyAccount(user)) throw BusinessRuleException("Action not available for this account")
        user.passwordHash = encodePassword(request.password)
        updateUserAndInvalidateSessions(user)
    }

    @Transactional
    fun changePassword(request: ChangePasswordRequest) {
        request.validate()
        val user = getAuthenticatedUser()
        if (isOAuthOnlyAccount(user)) throw BusinessRuleException("Action not available for this account")
        validatePassword(request.currentPassword, user.passwordHash)
        user.passwordHash = encodePassword(request.newPassword)
        updateUserAndInvalidateSessions(user)
    }

    private fun checkEmailUniqueness(email: String) {
        val emailUsages = userRepository.getEmailUsageCount(email.lowercase().trim())
        if (emailUsages > 0) throw UserAlreadyExistsException()
    }

    private fun encodePassword(rawPassword: String): String {
        return passwordEncoder.encode(rawPassword)!!
    }

    private fun getAuthenticatedUser(): User {
        val authenticatedUserId = currentUserProvider.getAuthenticatedUserId() ?: throw UnauthorizedException()
        return userRepository.findById(authenticatedUserId).orElseThrow(::UserNotFoundException)
    }

    private fun validateCurrencyCode(code: String) {
        if (!exchangeRateService.isCurrencySupported(code)) {
            throw BusinessRuleException("Currency not supported")
        }
    }

    private fun isOAuthOnlyAccount(user: User): Boolean {
        return user.passwordHash == null
    }

    private fun validatePassword(rawPassword: String, passwordHash: String?) {
        if (!passwordEncoder.matches(rawPassword, passwordHash))
            throw BusinessRuleException("Current password does not match provided password")
    }

    private fun updateUserAndInvalidateSessions(user: User) {
        userRepository.save(user)
        refreshTokenService.revokeAllByUserId(user.id!!)
    }
}
