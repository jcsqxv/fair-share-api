package com.devspace.fairshareapi.features.auth.service

import com.devspace.fairshareapi.core.exception.InvalidCredentialsException
import com.devspace.fairshareapi.core.exception.UserNotFoundException
import com.devspace.fairshareapi.core.security.JwtTokenProvider
import com.devspace.fairshareapi.core.security.TokenPair
import com.devspace.fairshareapi.features.account.domain.User
import com.devspace.fairshareapi.features.account.service.UserService
import com.devspace.fairshareapi.features.auth.dto.LoginRequest
import com.devspace.fairshareapi.features.auth.dto.RegisterRequest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.*
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder
import java.time.Instant
import java.util.*

class AuthServiceTest {

    private val userService: UserService = mock()
    private val passwordEncoder = BCryptPasswordEncoder()
    private val jwtTokenProvider: JwtTokenProvider = mock()
    private val refreshTokenService: RefreshTokenService = mock()
    private lateinit var service: AuthService

    @BeforeEach
    fun setup() {
        service = AuthService(userService, passwordEncoder, jwtTokenProvider, refreshTokenService)
    }

    @Test
    fun `register creates user and returns auth response`() {
        val userId = UUID.randomUUID()
        val user = buildUser(userId)
        val tokenPair = buildTokenPair()
        val request = RegisterRequest("test@example.com", "Password1", "Test User")

        whenever(userService.createUser(request.email, request.password, request.displayName)).thenReturn(user)
        whenever(jwtTokenProvider.generateTokenPair(userId, user.email)).thenReturn(tokenPair)

        val result = service.register(request)

        assertThat(result.accessToken).isEqualTo(tokenPair.accessToken)
        assertThat(result.refreshToken).isEqualTo(tokenPair.refreshToken)
        assertThat(result.user.id).isEqualTo(userId)
        verify(refreshTokenService).save(eq(userId), eq(tokenPair.jti), eq(tokenPair.refreshToken), any<Instant>())
    }

    @Test
    fun `login returns auth response for valid credentials`() {
        val userId = UUID.randomUUID()
        val rawPassword = "Password1"
        val user = buildUser(userId, passwordEncoder.encode(rawPassword))
        val tokenPair = buildTokenPair()
        val request = LoginRequest("test@example.com", rawPassword)

        whenever(userService.findByEmail(request.email)).thenReturn(user)
        whenever(jwtTokenProvider.generateTokenPair(userId, user.email)).thenReturn(tokenPair)

        val result = service.login(request)

        assertThat(result.accessToken).isEqualTo(tokenPair.accessToken)
        assertThat(result.user.id).isEqualTo(userId)
    }

    @Test
    fun `login throws InvalidCredentialsException for wrong password`() {
        val user = buildUser(passwordHash = passwordEncoder.encode("CorrectPassword1"))
        val request = LoginRequest("test@example.com", "WrongPassword1")

        whenever(userService.findByEmail(request.email)).thenReturn(user)

        assertThrows<InvalidCredentialsException> {
            service.login(request)
        }
    }

    @Test
    fun `login throws InvalidCredentialsException for non-existent email`() {
        val request = LoginRequest("test@example.com", "WrongPassword1")

        whenever(userService.findByEmail(request.email)).thenThrow(UserNotFoundException())

        assertThrows<InvalidCredentialsException> {
            service.login(request)
        }
    }

    @Test
    fun `login throws InvalidCredentialsException for OAuth-only account with no password`() {
        val user = buildUser(passwordHash = null)
        val request = LoginRequest("test@example.com", "Password1")

        whenever(userService.findByEmail(request.email)).thenReturn(user)

        assertThrows<InvalidCredentialsException> {
            service.login(request)
        }
    }

    private fun buildUser(
        id: UUID = UUID.randomUUID(),
        passwordHash: String? = BCryptPasswordEncoder().encode("Password1")
    ) = User(
        id = id,
        email = "test@example.com",
        displayName = "Test User",
        passwordHash = passwordHash
    )

    private fun buildTokenPair() = TokenPair(
        accessToken = "access-token",
        refreshToken = "refresh-token",
        jti = UUID.randomUUID(),
        accessExpiresIn = 900L,
        refreshExpiresIn = 1800L
    )
}
