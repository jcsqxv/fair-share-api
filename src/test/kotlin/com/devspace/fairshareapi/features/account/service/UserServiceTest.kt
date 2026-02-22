package com.devspace.fairshareapi.features.account.service

import com.devspace.fairshareapi.core.currency.service.ExchangeRateService
import com.devspace.fairshareapi.core.exception.BusinessRuleException
import com.devspace.fairshareapi.core.exception.UnauthorizedException
import com.devspace.fairshareapi.core.exception.UserAlreadyExistsException
import com.devspace.fairshareapi.core.security.CurrentUserProvider
import com.devspace.fairshareapi.features.account.domain.User
import com.devspace.fairshareapi.features.account.dto.UpdateAccountRequest
import com.devspace.fairshareapi.features.account.repository.UserRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.*
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder
import java.time.Instant
import java.util.*
import kotlin.test.assertNull

class UserServiceTest {

    private val userRepository: UserRepository = mock()
    private val passwordEncoder = BCryptPasswordEncoder()
    private val exchangeRateService: ExchangeRateService = mock()
    private val currentUserProvider: CurrentUserProvider = mock()
    private lateinit var service: UserService

    private val authenticatedUserId = UUID.randomUUID()

    @BeforeEach
    fun setup() {
        service = UserService(userRepository, passwordEncoder, exchangeRateService, currentUserProvider)
        whenever(currentUserProvider.getAuthenticatedUserId()).thenReturn(authenticatedUserId)
    }

    @Test
    fun `findByEmail returns user when found`() {
        val user = buildUser()
        whenever(userRepository.findByEmail("test@example.com")).thenReturn(user)

        val result = service.findByEmail("test@example.com")

        assertThat(result?.email).isEqualTo("test@example.com")
    }

    @Test
    fun `findByEmail returns null when not found`() {
        whenever(userRepository.findByEmail("missing@example.com")).thenReturn(null)

        val result = service.findByEmail("test@example.com")

        assertNull(result)
    }

    @Test
    fun `findById returns user when found`() {
        val user = buildUser()
        whenever(userRepository.findById(user.id!!)).thenReturn(Optional.of(user))

        val result = service.findById(user.id!!)

        assertThat(result?.id).isEqualTo(user.id)
    }

    @Test
    fun `findById returns null when not found`() {
        val userId = UUID.randomUUID()
        whenever(userRepository.findById(userId)).thenReturn(Optional.empty())

        val result = service.findById(userId)

        assertNull(result)
    }

    @Test
    fun `createUser saves and returns user when email is unique`() {
        whenever(userRepository.getEmailUsageCount("new@example.com")).thenReturn(0)
        whenever(userRepository.save(any<User>())).thenAnswer { it.arguments[0] as User }

        val result = service.createUser("new@example.com", "Password1", "Test User")

        assertThat(result.email).isEqualTo("new@example.com")
        assertThat(result.displayName).isEqualTo("Test User")
        assertThat(result.passwordHash).isNotEqualTo("Password1") // should be hashed
        verify(userRepository).save(any())
    }

    @Test
    fun `createUser throws UserAlreadyExistsException when email is taken`() {
        whenever(userRepository.getEmailUsageCount("taken@example.com")).thenReturn(1)

        assertThrows<UserAlreadyExistsException> {
            service.createUser("taken@example.com", "Password1", "Test User")
        }
    }

    @Test
    fun `createOAuthUser saves and returns user when email is unique`() {
        whenever(userRepository.getEmailUsageCount("new@example.com")).thenReturn(0)
        whenever(userRepository.save(any<User>())).thenAnswer { it.arguments[0] as User }

        val result = service.createOAuthUser("New@Example.com", "MyUser", "http://avatar.jpg")

        assertThat(result.email).isEqualTo("new@example.com")
        assertThat(result.displayName).isEqualTo("MyUser")
        assertThat(result.passwordHash).isNull() // should be null
        assertThat(result.avatarUrl).isEqualTo("http://avatar.jpg")
        verify(userRepository).save(any())
    }

    @Test
    fun `getAccountDetails returns user detail dto for authenticated user`() {
        val user = buildUser(authenticatedUserId)
        whenever(userRepository.findById(authenticatedUserId)).thenReturn(Optional.of(user))
        whenever(userRepository.getOAuthProvidersByUserId(authenticatedUserId)).thenReturn(setOf("google"))

        val result = service.getAccountDetails()

        assertThat(result.id).isEqualTo(authenticatedUserId)
        assertThat(result.email).isEqualTo(user.email)
        assertThat(result.linkedProviders).containsExactly("google")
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
        whenever(userRepository.findById(authenticatedUserId)).thenReturn(Optional.of(user))
        whenever(userRepository.save(any<User>())).thenAnswer { it.arguments[0] as User }
        whenever(userRepository.getOAuthProvidersByUserId(authenticatedUserId)).thenReturn(emptySet())

        val request = UpdateAccountRequest(displayName = "New Name", avatarUrl = null, defaultCurrency = null)
        val result = service.updateAccount(request)

        assertThat(result.displayName).isEqualTo("New Name")
    }

    @Test
    fun `updateAccount updates defaultCurrency when valid code provided`() {
        val user = buildUser(authenticatedUserId)
        whenever(userRepository.findById(authenticatedUserId)).thenReturn(Optional.of(user))
        whenever(userRepository.save(any<User>())).thenAnswer { it.arguments[0] as User }
        whenever(userRepository.getOAuthProvidersByUserId(authenticatedUserId)).thenReturn(emptySet())
        whenever(exchangeRateService.isCurrencySupported("GHS")).thenReturn(true)

        val request = UpdateAccountRequest(displayName = null, avatarUrl = null, defaultCurrency = "ghs")
        val result = service.updateAccount(request)

        assertThat(result.defaultCurrency).isEqualTo("GHS")
    }

    @Test
    fun `updateAccount throws BusinessRuleException for unsupported currency`() {
        val user = buildUser(authenticatedUserId)
        whenever(userRepository.findById(authenticatedUserId)).thenReturn(Optional.of(user))
        whenever(exchangeRateService.isCurrencySupported("XYZ")).thenReturn(false)

        val request = UpdateAccountRequest(displayName = null, avatarUrl = null, defaultCurrency = "xyz")

        assertThrows<BusinessRuleException> {
            service.updateAccount(request)
        }

        verify(userRepository, never()).save(any())
    }

    @Test
    fun `updateAccount does not modify fields when request values are null`() {
        val user = buildUser(authenticatedUserId)
        whenever(userRepository.findById(authenticatedUserId)).thenReturn(Optional.of(user))
        whenever(userRepository.getOAuthProvidersByUserId(authenticatedUserId)).thenReturn(emptySet())

        val request = UpdateAccountRequest(displayName = null, avatarUrl = null, defaultCurrency = null)
        val result = service.updateAccount(request)

        assertThat(result.displayName).isEqualTo(user.displayName)
        assertThat(result.defaultCurrency).isEqualTo(user.defaultCurrency)
        verify(userRepository, never()).save(any())
    }

    private fun buildUser(userId: UUID? = UUID.randomUUID()) = User(
        id = userId,
        email = "test@example.com",
        displayName = "Test User",
        passwordHash = passwordEncoder.encode("Password1"),
        defaultCurrency = "USD",
        createdAt = Instant.now()
    )
}
