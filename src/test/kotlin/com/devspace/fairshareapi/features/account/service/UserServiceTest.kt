package com.devspace.fairshareapi.features.account.service

import com.devspace.fairshareapi.core.currency.service.ExchangeRateService
import com.devspace.fairshareapi.core.exception.BusinessRuleException
import com.devspace.fairshareapi.core.exception.InvalidCredentialsException
import com.devspace.fairshareapi.core.exception.UnauthorizedException
import com.devspace.fairshareapi.core.exception.UserAlreadyExistsException
import com.devspace.fairshareapi.core.security.CurrentUserProvider
import com.devspace.fairshareapi.features.account.domain.User
import com.devspace.fairshareapi.features.account.dto.ChangePasswordRequest
import com.devspace.fairshareapi.features.account.dto.SetPasswordRequest
import com.devspace.fairshareapi.features.account.dto.UpdateAccountRequest
import com.devspace.fairshareapi.features.account.repository.UserRepository
import com.devspace.fairshareapi.features.auth.service.RefreshTokenService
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
    private val refreshTokenService: RefreshTokenService = mock()
    private lateinit var service: UserService

    private val authenticatedUserId = UUID.randomUUID()

    @BeforeEach
    fun setup() {
        service = UserService(userRepository, passwordEncoder, exchangeRateService, currentUserProvider, refreshTokenService)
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
    fun `findAllByIds returns map of userId to user for all found users`() {
        val id1 = UUID.randomUUID()
        val id2 = UUID.randomUUID()
        val user1 = buildUser(id1)
        val user2 = buildUser(id2)
        whenever(userRepository.findAllById(setOf(id1, id2))).thenReturn(listOf(user1, user2))

        val result = service.findAllByIds(setOf(id1, id2))

        assertThat(result).hasSize(2)
        assertThat(result[id1]).isEqualTo(user1)
        assertThat(result[id2]).isEqualTo(user2)
    }

    @Test
    fun `findAllByIds returns null value for missing user`() {
        val id1 = UUID.randomUUID()
        val id2 = UUID.randomUUID()
        val user1 = buildUser(id1)
        whenever(userRepository.findAllById(setOf(id1, id2))).thenReturn(listOf(user1))

        val result = service.findAllByIds(setOf(id1, id2))

        assertThat(result).hasSize(2)
        assertThat(result[id1]).isEqualTo(user1)
        assertThat(result[id2]).isNull()
    }

    @Test
    fun `findAllByIds returns empty map for empty input`() {
        whenever(userRepository.findAllById(emptySet<UUID>())).thenReturn(emptyList())

        val result = service.findAllByIds(emptySet())

        assertThat(result).isEmpty()
    }

    @Test
    fun `findAllByIds returns all null values when no users found`() {
        val id1 = UUID.randomUUID()
        val id2 = UUID.randomUUID()
        whenever(userRepository.findAllById(setOf(id1, id2))).thenReturn(emptyList())

        val result = service.findAllByIds(setOf(id1, id2))

        assertThat(result).hasSize(2)
        assertThat(result[id1]).isNull()
        assertThat(result[id2]).isNull()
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
        doNothing().`when`(exchangeRateService).validateCurrencyCode("GHS")

        val request = UpdateAccountRequest(displayName = null, avatarUrl = null, defaultCurrency = "ghs")
        val result = service.updateAccount(request)

        assertThat(result.defaultCurrency).isEqualTo("GHS")
    }

    @Test
    fun `updateAccount throws BusinessRuleException for unsupported currency`() {
        val user = buildUser(authenticatedUserId)
        whenever(userRepository.findById(authenticatedUserId)).thenReturn(Optional.of(user))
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
        whenever(userRepository.findById(authenticatedUserId)).thenReturn(Optional.of(user))
        whenever(userRepository.getOAuthProvidersByUserId(authenticatedUserId)).thenReturn(emptySet())

        val request = UpdateAccountRequest(displayName = null, avatarUrl = null, defaultCurrency = null)
        val result = service.updateAccount(request)

        assertThat(result.displayName).isEqualTo(user.displayName)
        assertThat(result.defaultCurrency).isEqualTo(user.defaultCurrency)
        verify(userRepository, never()).save(any())
    }

    @Test
    fun `changePassword succeeds and invalidates all sessions`() {
        val user = buildUser(
            userId = authenticatedUserId,
            passwordHash = passwordEncoder.encode("OldPassword1")
        )
        whenever(userRepository.findById(authenticatedUserId)).thenReturn(Optional.of(user))
        whenever(userRepository.save(any<User>())).thenAnswer { it.arguments[0] as User }

        service.changePassword(ChangePasswordRequest("OldPassword1", "NewPassword1"))

        verify(userRepository).save(any())
        verify(refreshTokenService).revokeAllByUserId(authenticatedUserId)
    }

    @Test
    fun `changePassword throws InvalidCredentialsException for wrong current password`() {
        val user = buildUser(passwordHash = passwordEncoder.encode("OldPassword1"))
        whenever(userRepository.findById(authenticatedUserId)).thenReturn(Optional.of(user))

        assertThrows<InvalidCredentialsException> {
            service.changePassword(ChangePasswordRequest("WrongPassword1", "NewPassword1"))
        }

        verify(userRepository, never()).save(any())
    }

    @Test
    fun `changePassword throws BusinessRuleException when new password same as current`() {
        val user = buildUser(passwordHash = passwordEncoder.encode("SamePassword1"))
        whenever(userRepository.findById(authenticatedUserId)).thenReturn(Optional.of(user))

        assertThrows<BusinessRuleException> {
            service.changePassword(ChangePasswordRequest("SamePassword1", "SamePassword1"))
        }

        verify(userRepository, never()).save(any())
    }

    @Test
    fun `changePassword throws BusinessRuleException for OAuth-only account`() {
        val user = buildUser(passwordHash = null)
        whenever(userRepository.findById(authenticatedUserId)).thenReturn(Optional.of(user))

        assertThrows<BusinessRuleException> {
            service.changePassword(ChangePasswordRequest("AnyPassword1", "NewPassword1"))
        }

        verify(userRepository, never()).save(any())
    }

    @Test
    fun `setPassword succeeds for OAuth-only account`() {
        val user = buildUser(userId = authenticatedUserId, passwordHash = null)
        whenever(userRepository.findById(authenticatedUserId)).thenReturn(Optional.of(user))
        whenever(userRepository.save(any<User>())).thenAnswer { it.arguments[0] as User }

        service.setPassword(SetPasswordRequest("NewPassword1"))

        verify(userRepository).save(any())
        verify(refreshTokenService).revokeAllByUserId(authenticatedUserId)
    }

    @Test
    fun `setPassword throws BusinessRuleException when account already has a password`() {
        val user = buildUser(passwordHash = passwordEncoder.encode("ExistingPassword1"))
        whenever(userRepository.findById(authenticatedUserId)).thenReturn(Optional.of(user))

        assertThrows<BusinessRuleException> {
            service.setPassword(SetPasswordRequest("NewPassword1"))
        }

        verify(userRepository, never()).save(any())
    }

    private fun buildUser(userId: UUID? = UUID.randomUUID(), passwordHash: String? = null) = User(
        id = userId,
        email = "test@example.com",
        displayName = "Test User",
        passwordHash = passwordHash,
        defaultCurrency = "USD",
        createdAt = Instant.now()
    )
}
