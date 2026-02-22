package com.devspace.fairshareapi.features.auth.service

import com.devspace.fairshareapi.core.exception.BusinessRuleException
import com.devspace.fairshareapi.features.account.domain.User
import com.devspace.fairshareapi.features.account.service.UserService
import com.devspace.fairshareapi.features.auth.domain.OAuthAccount
import com.devspace.fairshareapi.features.auth.dto.GoogleOAuth2UserInfo
import com.devspace.fairshareapi.features.auth.repository.OAuthAccountRepository
import org.slf4j.LoggerFactory
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.*

@Service
class OAuth2UserService(
    private val oAuthAccountRepository: OAuthAccountRepository,
    private val userService: UserService
) {
    companion object {
        private const val PROVIDER = "google"
    }

    private val logger = LoggerFactory.getLogger(this::class.java)

    @Transactional
    fun processOAuth2User(userInfo: GoogleOAuth2UserInfo): User {
        val email = normalizeEmail(userInfo.email)
            ?: throw BusinessRuleException("Google did not return any email for this user")

        oAuthAccountRepository.getByProviderDetails(PROVIDER, userInfo.id)?.let { account ->
            return userService.findById(account.userId)
                ?: throw IllegalStateException("Orphaned OAuthAccount: id=${account.id}, userId=${account.userId}")
        }

        val user = getOrCreateUserByEmail(email, userInfo.name, userInfo.avatarUrl)
        linkOrGetOAuthAccount(userInfo.id, email, user.id!!)
        return user
    }

    private fun getOrCreateUserByEmail(email: String, name: String?, avatarUrl: String?): User {
        userService.findByEmail(email)?.let { return it }

        return try {
            createOAuthUser(email, name, avatarUrl)
        } catch (ex: DataIntegrityViolationException) {
            userService.findByEmail(email) ?: throw ex
        }
    }

    private fun linkOrGetOAuthAccount(providerUserId: String, email: String, userId: UUID) {
        try {
            createOAuthAccount(userId, providerUserId, email)
        } catch (ex: DataIntegrityViolationException) {
            val existing = oAuthAccountRepository.getByProviderDetails(PROVIDER, providerUserId) ?: throw ex
            if (existing.userId != userId) {
                throw BusinessRuleException("OAuthAccount already linked to a different user")
            }
        }
    }

    private fun createOAuthAccount(userId: UUID, providerUserId: String, email: String?) {
        oAuthAccountRepository.save(
            OAuthAccount(
                userId = userId,
                provider = PROVIDER,
                providerUserId = providerUserId,
                email = normalizeEmail(email)
            )
        )
    }

    private fun createOAuthUser(email: String, displayName: String?, avatarUrl: String?): User {
        return userService.createOAuthUser(email, displayName, avatarUrl)
    }

    private fun normalizeEmail(email: String?): String? {
        return email?.lowercase()?.trim()
    }
}
