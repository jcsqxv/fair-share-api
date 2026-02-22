package com.devspace.fairshareapi.features.auth.service

import com.devspace.fairshareapi.core.exception.BusinessRuleException
import com.devspace.fairshareapi.core.exception.UserNotFoundException
import com.devspace.fairshareapi.features.account.domain.User
import com.devspace.fairshareapi.features.account.service.UserService
import com.devspace.fairshareapi.features.auth.domain.OAuthAccount
import com.devspace.fairshareapi.features.auth.dto.GoogleOAuth2UserInfo
import com.devspace.fairshareapi.features.auth.repository.OAuthAccountRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.*
import java.util.*

class OAuth2UserServiceTest {

    private val oAuthAccountRepository: OAuthAccountRepository = mock()
    private val userService: UserService = mock()
    private lateinit var service: OAuth2UserService

    @BeforeEach
    fun setup() {
        service = OAuth2UserService(oAuthAccountRepository, userService)
    }

    @Test
    fun `processOAuth2User throws BusinessRuleException when email is null`() {
        val userInfo = buildUserInfo(email = null)

        assertThrows<BusinessRuleException> {
            service.processOAuth2User(userInfo)
        }
    }

    @Test
    fun `processOAuth2User returns existing user when OAuthAccount already exists`() {
        val userId = UUID.randomUUID()
        val user = buildUser(userId)
        val oAuthAccount = buildOAuthAccount(userId)
        val userInfo = buildUserInfo()

        whenever(oAuthAccountRepository.getByProviderDetails("google", userInfo.id)).thenReturn(oAuthAccount)
        whenever(userService.findById(userId)).thenReturn(user)

        val result = service.processOAuth2User(userInfo)

        assertThat(result.id).isEqualTo(userId)
        verify(oAuthAccountRepository, never()).save(any())
    }

    @Test
    fun `processOAuth2User throws IllegalStateException when OAuthAccount has orphaned userId`() {
        val oAuthAccount = buildOAuthAccount(UUID.randomUUID())
        val userInfo = buildUserInfo()

        whenever(oAuthAccountRepository.getByProviderDetails("google", userInfo.id)).thenReturn(oAuthAccount)
        whenever(userService.findById(oAuthAccount.userId)).thenThrow(UserNotFoundException())

        assertThrows<IllegalStateException> {
            service.processOAuth2User(userInfo)
        }
    }

    @Test
    fun `processOAuth2User links Google to existing email-password user`() {
        val userId = UUID.randomUUID()
        val user = buildUser(userId)
        val userInfo = buildUserInfo()

        whenever(oAuthAccountRepository.getByProviderDetails("google", userInfo.id)).thenReturn(null)
        whenever(userService.findByEmail(userInfo.email!!)).thenReturn(user)

        val result = service.processOAuth2User(userInfo)

        assertThat(result.id).isEqualTo(userId)
        verify(oAuthAccountRepository).save(any())
    }

    @Test
    fun `processOAuth2User creates new user when no existing account found`() {
        val newUser = buildUser()
        val userInfo = buildUserInfo()

        whenever(oAuthAccountRepository.getByProviderDetails("google", userInfo.id)).thenReturn(null)
        whenever(userService.findByEmail(userInfo.email!!)).thenThrow(UserNotFoundException())
        whenever(userService.createOAuthUser(userInfo.email, userInfo.name, userInfo.avatarUrl)).thenReturn(newUser)

        val result = service.processOAuth2User(userInfo)

        assertThat(result.id).isEqualTo(newUser.id)
        verify(userService).createOAuthUser(userInfo.email, userInfo.name, userInfo.avatarUrl)
        verify(oAuthAccountRepository).save(any())
    }

    private fun buildUser(id: UUID = UUID.randomUUID()) = User(
        id = id,
        email = "test@example.com",
        displayName = "Test User"
    )

    private fun buildOAuthAccount(userId: UUID) = OAuthAccount(
        id = UUID.randomUUID(),
        userId = userId,
        provider = "google",
        providerUserId = "google-user-id-123",
        email = "test@example.com"
    )

    private fun buildUserInfo(email: String? = "test@example.com") = GoogleOAuth2UserInfo(
        id = "google-user-id-123",
        email = email,
        name = "Test User",
        avatarUrl = "https://example.com/avatar.jpg"
    )
}
