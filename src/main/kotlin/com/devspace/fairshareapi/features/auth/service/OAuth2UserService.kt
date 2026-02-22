package com.devspace.fairshareapi.features.auth.service

import com.devspace.fairshareapi.core.exception.BusinessRuleException
import com.devspace.fairshareapi.core.exception.UserNotFoundException
import com.devspace.fairshareapi.features.account.domain.User
import com.devspace.fairshareapi.features.account.service.UserService
import com.devspace.fairshareapi.features.auth.domain.OAuthAccount
import com.devspace.fairshareapi.features.auth.dto.GoogleOAuth2UserInfo
import com.devspace.fairshareapi.features.auth.repository.OAuthAccountRepository
import org.slf4j.LoggerFactory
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
        if (userInfo.email == null) {
            throw BusinessRuleException(message = "Google did not return any email for this user")
        }

        val oAuthAccount = oAuthAccountRepository.getByProviderDetails(PROVIDER, userInfo.id)

        return if (oAuthAccount != null) {
            handleExistingOAuthAccount(oAuthAccount)
        } else {
            handleNewOAuthAccount(userInfo)
        }
    }

    private fun handleExistingOAuthAccount(oAuthAccount: OAuthAccount): User {
        return try {
            userService.findById(oAuthAccount.userId)
        } catch (ex: UserNotFoundException) {
            logger.debug(
                "Orphaned OAuthAccount detected: oauthAccountId={}, userId={} has no corresponding User record",
                oAuthAccount.id,
                oAuthAccount.userId,
                ex
            )
            throw IllegalStateException()
        }
    }

    private fun handleNewOAuthAccount(userInfo: GoogleOAuth2UserInfo): User {
        val user = try {
            userService.findByEmail(userInfo.email!!)
        } catch (_: UserNotFoundException) {
            createOAuthUser(userInfo.email!!, userInfo.name, userInfo.avatarUrl)
        }
        createOAuthAccount(user.id!!, userInfo.id, userInfo.email)
        return user
    }

    private fun createOAuthAccount(userId: UUID, providerUserId: String, email: String?) {
        oAuthAccountRepository.save(
            OAuthAccount(
                userId = userId,
                provider = PROVIDER,
                providerUserId = providerUserId,
                email = email?.lowercase()?.trim()
            )
        )
    }

    private fun createOAuthUser(email: String, displayName: String?, avatarUrl: String?): User {
        return userService.createOAuthUser(email, displayName, avatarUrl)
    }
}
