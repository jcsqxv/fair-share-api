package com.devspace.fairshareapi.users.service


import com.devspace.fairshareapi.currencies.service.ExchangeRateService
import com.devspace.fairshareapi.shared.exception.BusinessRuleException
import com.devspace.fairshareapi.shared.exception.UnauthorizedException
import com.devspace.fairshareapi.shared.security.CurrentUserProvider
import com.devspace.fairshareapi.users.domain.User
import com.devspace.fairshareapi.users.dto.UpdateAccountRequest
import com.devspace.fairshareapi.users.repository.UserRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.*
import java.time.Instant
import java.util.*

class UserServiceTest {

    private val userRepository: UserRepository = mock()
    private val exchangeRateService: ExchangeRateService = mock()
    private val currentUserProvider: CurrentUserProvider = mock()
    private lateinit var service: UserService

    private val authenticatedUserId = UUID.randomUUID()

    @BeforeEach
    fun setup() {
        service = UserService(userRepository, exchangeRateService, currentUserProvider)
        whenever(currentUserProvider.getAuthenticatedUserId()).thenReturn(authenticatedUserId)
    }


    @Test
    fun `getAccountDetails returns user detail dto for authenticated user`() {
        val user = buildUser(authenticatedUserId)
        whenever(userRepository.getReferenceById(authenticatedUserId)).thenReturn(user)
        whenever(userRepository.getLinkedProvidersByUserId(authenticatedUserId)).thenReturn(setOf("keycloak"))

        val result = service.getAccountDetails()

        assertThat(result.id).isEqualTo(authenticatedUserId)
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
        val user = buildUser(authenticatedUserId)
        whenever(userRepository.getReferenceById(authenticatedUserId)).thenReturn(user)
        whenever(userRepository.save(any<User>())).thenAnswer { it.arguments[0] as User }
        whenever(userRepository.getLinkedProvidersByUserId(authenticatedUserId)).thenReturn(emptySet())

        val request = UpdateAccountRequest(displayName = "New Name", avatarUrl = null, defaultCurrency = null)
        val result = service.updateAccount(request)

        assertThat(result.displayName).isEqualTo("New Name")
    }

    @Test
    fun `updateAccount updates defaultCurrency when valid code provided`() {
        val user = buildUser(authenticatedUserId)
        whenever(userRepository.getReferenceById(authenticatedUserId)).thenReturn(user)
        whenever(userRepository.save(any<User>())).thenAnswer { it.arguments[0] as User }
        whenever(userRepository.getLinkedProvidersByUserId(authenticatedUserId)).thenReturn(emptySet())
        doNothing().`when`(exchangeRateService).validateCurrencyCode("GHS")

        val request = UpdateAccountRequest(displayName = null, avatarUrl = null, defaultCurrency = "ghs")
        val result = service.updateAccount(request)

        assertThat(result.defaultCurrency).isEqualTo("GHS")
    }

    @Test
    fun `updateAccount throws BusinessRuleException for unsupported currency`() {
        val user = buildUser(authenticatedUserId)
        whenever(userRepository.getReferenceById(authenticatedUserId)).thenReturn(user)
        whenever(exchangeRateService.validateCurrencyCode("XYZ"))
            .thenThrow(BusinessRuleException("Currency not supported"))

        val request = UpdateAccountRequest(displayName = null, avatarUrl = null, defaultCurrency = "xyz")

        assertThrows<BusinessRuleException> {
            service.updateAccount(request)
        }

        verify(userRepository, never()).save(any())
    }

    @Test
    fun `updateAccount does not modify fields when request values are null`() {
        val user = buildUser(authenticatedUserId)
        whenever(userRepository.getReferenceById(authenticatedUserId)).thenReturn(user)
        whenever(userRepository.getLinkedProvidersByUserId(authenticatedUserId)).thenReturn(emptySet())

        val request = UpdateAccountRequest(displayName = null, avatarUrl = null, defaultCurrency = null)
        val result = service.updateAccount(request)

        assertThat(result.displayName).isEqualTo(user.displayName)
        assertThat(result.defaultCurrency).isEqualTo(user.defaultCurrency)
        verify(userRepository, never()).save(any())
    }

    private fun buildUser(userId: UUID? = null) = User(
        id = userId ?: UUID.randomUUID(),
        email = "test@example.com",
        displayName = "Test User",
        defaultCurrency = "USD",
        createdAt = Instant.now()
    )
}
