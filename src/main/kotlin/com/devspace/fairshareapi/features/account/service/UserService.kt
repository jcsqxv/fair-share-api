package com.devspace.fairshareapi.features.account.service

import com.devspace.fairshareapi.core.exception.UnauthorizedException
import com.devspace.fairshareapi.core.exception.UserAlreadyExistsException
import com.devspace.fairshareapi.core.exception.UserNotFoundException
import com.devspace.fairshareapi.core.security.SecurityUtils
import com.devspace.fairshareapi.features.account.domain.User
import com.devspace.fairshareapi.features.account.dto.UserDetailDTO
import com.devspace.fairshareapi.features.account.repository.UserRepository
import org.slf4j.LoggerFactory
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.*

@Service
class UserService(
    private val userRepository: UserRepository,
    private val passwordEncoder: PasswordEncoder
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
        val authenticatedUserId = SecurityUtils.getAuthenticatedUserId() ?: throw UnauthorizedException()
        val user = userRepository.findById(authenticatedUserId).orElseThrow(::UserNotFoundException)
        val providers = userRepository.getOAuthProvidersByUserId(authenticatedUserId)
        return UserDetailDTO(user, providers)
    }

    private fun checkEmailUniqueness(email: String) {
        val emailUsages = userRepository.getEmailUsageCount(email.lowercase().trim())
        if (emailUsages > 0) throw UserAlreadyExistsException()
    }

    private fun encodePassword(rawPassword: String): String {
        return passwordEncoder.encode(rawPassword)!!
    }
}
