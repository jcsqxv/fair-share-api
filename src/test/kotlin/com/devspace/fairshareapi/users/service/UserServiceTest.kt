package com.devspace.fairshareapi.users.service

import com.devspace.fairshareapi.currencies.service.ExchangeRateService
import com.devspace.fairshareapi.shared.exception.BusinessRuleException
import com.devspace.fairshareapi.shared.exception.UnauthorizedException
import com.devspace.fairshareapi.shared.security.CurrentUserProvider
import com.devspace.fairshareapi.shared.storage.ImageUrls
import com.devspace.fairshareapi.users.domain.ExternalIdentity
import com.devspace.fairshareapi.users.domain.User
import com.devspace.fairshareapi.users.dto.UpdateAccountRequest
import com.devspace.fairshareapi.users.repository.UserRepository
import com.devspace.fairshareapi.users.repository.UserSeenRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.any
import org.mockito.kotlin.doNothing
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.time.Instant
import java.util.UUID

class UserServiceTest {
    private val userRepository: UserRepository = mock()
    private val exchangeRateService: ExchangeRateService = mock()
    private val currentUserProvider: CurrentUserProvider = mock()
    private val userSeenRepository: UserSeenRepository = mock()
    private lateinit var service: UserService

    private val authenticatedUserId = UUID.randomUUID()

    @BeforeEach
    fun setup() {
        service =
            UserService(
                userRepository,
                exchangeRateService,
                currentUserProvider,
                ImageUrls(mock()),
                mock(),
                userSeenRepository,
                mock(),
                mock(),
            )
        whenever(currentUserProvider.getAuthenticatedUserId()).thenReturn(authenticatedUserId)
        whenever(userSeenRepository.lockAccount(authenticatedUserId)).thenReturn(true)
    }

    @Test
    fun `getAccountDetails returns user detail dto for authenticated user`() {
        val user = buildUser()
        user.addExternalIdentity(ExternalIdentity(user = user, providerName = "keycloak", externalSubject = "sub"))
        whenever(userRepository.findByIdWithIdentities(authenticatedUserId)).thenReturn(user)

        val result = service.getAccountDetails()

        assertThat(result.email).isEqualTo(user.email)
        assertThat(result.linkedProviders).containsExactly("keycloak")
    }

    @Test
    fun `getAccountDetails throws UnauthorizedException when no authenticated user`() {
        whenever(currentUserProvider.getAuthenticatedUserId()).thenReturn(null)

        assertThrows<UnauthorizedException> {
            service.getAccountDetails()
        }
    }

    @Test
    fun `updateAccount updates displayName when provided`() {
        val user = buildUser()
        whenever(userRepository.findByIdWithIdentities(authenticatedUserId)).thenReturn(user)
        whenever(userRepository.save(any<User>())).thenAnswer { it.arguments[0] as User }

        val request = UpdateAccountRequest(displayName = "New Name", defaultCurrency = null)
        val result = service.updateAccount(request)

        assertThat(result.displayName).isEqualTo("New Name")
    }

    @Test
    fun `updateAccount updates defaultCurrency when valid code provided`() {
        val user = buildUser()
        whenever(userRepository.findByIdWithIdentities(authenticatedUserId)).thenReturn(user)
        whenever(userRepository.save(any<User>())).thenAnswer { it.arguments[0] as User }
        doNothing().`when`(exchangeRateService).validateCurrencyCode("GHS")

        val request = UpdateAccountRequest(displayName = null, defaultCurrency = "ghs")
        val result = service.updateAccount(request)

        assertThat(result.defaultCurrency).isEqualTo("GHS")
    }

    @Test
    fun `updateAccount throws BusinessRuleException for unsupported currency`() {
        val user = buildUser()
        whenever(userRepository.findByIdWithIdentities(authenticatedUserId)).thenReturn(user)
        whenever(exchangeRateService.validateCurrencyCode("XYZ"))
            .thenThrow(BusinessRuleException("Currency not supported"))

        val request = UpdateAccountRequest(displayName = null, defaultCurrency = "xyz")

        assertThrows<BusinessRuleException> {
            service.updateAccount(request)
        }

        verify(userRepository, never()).save(any())
    }

    @Test
    fun `updateAccount does not modify fields when request values are null`() {
        val user = buildUser()
        whenever(userRepository.findByIdWithIdentities(authenticatedUserId)).thenReturn(user)

        val request = UpdateAccountRequest(displayName = null, defaultCurrency = null)
        val result = service.updateAccount(request)

        assertThat(result.displayName).isEqualTo(user.displayName)
        assertThat(result.defaultCurrency).isEqualTo(user.defaultCurrency)
        verify(userRepository, never()).save(any())
    }

    private fun buildUser() =
        User(
            email = "test@example.com",
            displayName = "Test User",
            defaultCurrency = "USD",
            createdAt = Instant.now(),
        )
}
