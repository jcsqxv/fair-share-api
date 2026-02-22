package com.devspace.fairshareapi.features.auth.service

import com.devspace.fairshareapi.core.exception.InvalidCredentialsException
import com.devspace.fairshareapi.core.exception.InvalidTokenException
import com.devspace.fairshareapi.core.security.jwt.JwtTokenProvider
import com.devspace.fairshareapi.core.security.jwt.TokenPair
import com.devspace.fairshareapi.features.account.domain.User
import com.devspace.fairshareapi.features.account.service.UserService
import com.devspace.fairshareapi.features.auth.domain.RefreshToken
import com.devspace.fairshareapi.features.auth.dto.LoginRequest
import com.devspace.fairshareapi.features.auth.dto.LogoutRequest
import com.devspace.fairshareapi.features.auth.dto.RefreshRequest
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

        whenever(userService.findByEmail(request.email)).thenReturn(null)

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

    @Test
    fun `refresh returns new token pair for valid refresh token`() {
        val userId = UUID.randomUUID()
        val jti = UUID.randomUUID()
        val user = buildUser(userId)
        val storedToken = buildRefreshToken(userId, jti)
        val newTokenPair = buildTokenPair()
        val rawRefreshToken = "raw-refresh-token"

        whenever(jwtTokenProvider.extractTokenType(rawRefreshToken)).thenReturn("REFRESH")
        whenever(jwtTokenProvider.extractJti(rawRefreshToken)).thenReturn(jti)
        whenever(jwtTokenProvider.extractUserId(rawRefreshToken)).thenReturn(userId)
        whenever(refreshTokenService.validate(jti, rawRefreshToken)).thenReturn(storedToken)
        whenever(userService.findById(userId)).thenReturn(user)
        whenever(jwtTokenProvider.generateTokenPair(userId, user.email)).thenReturn(newTokenPair)

        val result = service.refresh(RefreshRequest(rawRefreshToken))

        assertThat(result.accessToken).isEqualTo(newTokenPair.accessToken)
        assertThat(result.refreshToken).isEqualTo(newTokenPair.refreshToken)
        verify(refreshTokenService).revoke(jti)
        verify(refreshTokenService).save(
            eq(userId),
            eq(newTokenPair.jti),
            eq(newTokenPair.refreshToken),
            any<Instant>()
        )
    }

    @Test
    fun `refresh throws InvalidTokenException for invalid refresh token`() {
        val jti = UUID.randomUUID()
        val invalidToken = "invalid-token"

        whenever(jwtTokenProvider.extractJti(invalidToken)).thenReturn(jti)
        whenever(refreshTokenService.validate(jti, invalidToken))
            .thenThrow(InvalidTokenException("Invalid refresh token"))

        assertThrows<InvalidTokenException> {
            service.refresh(RefreshRequest(invalidToken))
        }

        verify(refreshTokenService, never()).revoke(any())
    }

    @Test
    fun `refresh throws InvalidTokenException when user not found`() {
        val userId = UUID.randomUUID()
        val jti = UUID.randomUUID()
        val storedToken = buildRefreshToken(userId, jti)
        val rawRefreshToken = "raw-refresh-token-user-missing"

        whenever(jwtTokenProvider.extractTokenType(rawRefreshToken)).thenReturn("REFRESH")
        whenever(jwtTokenProvider.extractJti(rawRefreshToken)).thenReturn(jti)
        whenever(jwtTokenProvider.extractUserId(rawRefreshToken)).thenReturn(userId)
        whenever(refreshTokenService.validate(jti, rawRefreshToken)).thenReturn(storedToken)
        whenever(userService.findById(userId)).thenReturn(null)

        assertThrows<InvalidTokenException> {
            service.refresh(RefreshRequest(rawRefreshToken))
        }
    }

    @Test
    fun `refresh throws InvalidTokenException for access token`() {
        val accessToken = "raw-access-token"

        whenever(jwtTokenProvider.extractTokenType(accessToken)).thenReturn("ACCESS")

        assertThrows<InvalidTokenException> {
            service.refresh(RefreshRequest(accessToken))
        }
    }

    @Test
    fun `logout revokes refresh token`() {
        val jti = UUID.randomUUID()
        val rawRefreshToken = "raw-refresh-token"

        whenever(jwtTokenProvider.extractJti(rawRefreshToken)).thenReturn(jti)

        service.logout(LogoutRequest(rawRefreshToken))

        verify(refreshTokenService).revoke(jti)
    }

    @Test
    fun `logout does not throw for already revoked token`() {
        val jti = UUID.randomUUID()
        val revokedToken = "revoked-token"

        whenever(jwtTokenProvider.extractJti(revokedToken)).thenReturn(jti)
        whenever(refreshTokenService.revoke(jti)).thenThrow(InvalidTokenException("Already revoked"))

        service.logout(LogoutRequest(revokedToken))
    }

    @Test
    fun `logout does not throw for malformed token`() {
        val malformedToken = "malformed"

        whenever(jwtTokenProvider.extractJti(malformedToken)).thenThrow(RuntimeException("Parse error"))

        service.logout(LogoutRequest(malformedToken))
    }

    private fun buildUser(
        id: UUID = UUID.randomUUID(),
        passwordHash: String? = passwordEncoder.encode("Password1")
    ) = User(
        id = id,
        email = "test@example.com",
        displayName = "Test User",
        passwordHash = passwordHash
    )

    private fun buildRefreshToken(userId: UUID, jti: UUID) = RefreshToken(
        userId = userId,
        jti = jti,
        tokenHash = "hashed-token",
        expiresAt = Instant.now().plusSeconds(2592000)
    )

    private fun buildTokenPair() = TokenPair(
        accessToken = "access-token",
        refreshToken = "refresh-token",
        jti = UUID.randomUUID(),
        accessExpiresIn = 900L,
        refreshExpiresIn = 1800L
    )
}
