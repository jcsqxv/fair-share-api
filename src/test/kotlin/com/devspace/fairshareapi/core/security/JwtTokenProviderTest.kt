package com.devspace.fairshareapi.core.security

import com.devspace.fairshareapi.core.security.jwt.JwtTokenProvider
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.*
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class JwtTokenProviderTest {

    private lateinit var jwtTokenProvider: JwtTokenProvider

    @BeforeEach
    fun setup() {
        jwtTokenProvider = JwtTokenProvider(
            jwtSecret = "test-secret-key-that-is-long-enough-for-hs-256-algorithm",
            jwtAccessTokenTTL = 15,
            jwtRefreshTokenTTL = 30
        )
    }

    @Test
    fun `generateTokenPair returns valid access and refresh tokens`() {
        val userId = UUID.randomUUID()
        val email = "test@example.com"

        val tokenPair = jwtTokenProvider.generateTokenPair(userId, email)

        assertNotNull(tokenPair.accessToken)
        assertNotNull(tokenPair.refreshToken)
        assertNotNull(tokenPair.jti)
        assertTrue(tokenPair.accessExpiresIn > 0)
        assertTrue(tokenPair.refreshExpiresIn > 0)
    }

    @Test
    fun `validateToken returns true for valid token`() {
        val tokenPair = jwtTokenProvider.generateTokenPair(UUID.randomUUID(), "test@example.com")

        val result = jwtTokenProvider.validateToken(tokenPair.accessToken)

        assertTrue(result)
    }

    @Test
    fun `validateToken returns false for expired token`() {
        val expiredJwtProvider = JwtTokenProvider(
            jwtSecret = "test-secret-key-that-is-long-enough-for-hs-256-algorithm",
            jwtAccessTokenTTL = 0,
            jwtRefreshTokenTTL = 30
        )
        val tokenPair = expiredJwtProvider.generateTokenPair(UUID.randomUUID(), "test@example.com")
        Thread.sleep(50)

        val result = jwtTokenProvider.validateToken(tokenPair.accessToken)

        assertFalse(result)
    }

    @Test
    fun `validateToken returns false for tampered token`() {
        val tokenPair = jwtTokenProvider.generateTokenPair(UUID.randomUUID(), "test@example.com")
        val tamperedToken = tokenPair.accessToken.dropLast(5) + "XXXXX"

        val result = jwtTokenProvider.validateToken(tamperedToken)

        assertFalse(result)
    }

    @Test
    fun `extractUserId returns correct userId from token`() {
        val userId = UUID.randomUUID()
        val tokenPair = jwtTokenProvider.generateTokenPair(userId, "test@example.com")

        val extractedUserId = jwtTokenProvider.extractUserId(tokenPair.accessToken)

        assertEquals(userId, extractedUserId)
    }

    @Test
    fun `extractEmail returns correct email from token`() {
        val email = "test@example.com"
        val tokenPair = jwtTokenProvider.generateTokenPair(UUID.randomUUID(), email)

        val extractedEmail = jwtTokenProvider.extractEmail(tokenPair.accessToken)

        assertEquals(email, extractedEmail)
    }

    @Test
    fun `extractJti returns correct jti from refresh token`() {
        val tokenPair = jwtTokenProvider.generateTokenPair(UUID.randomUUID(), "test@example.com")

        val extractedJti = jwtTokenProvider.extractJti(tokenPair.refreshToken)

        assertEquals(tokenPair.jti, extractedJti)
    }

    @Test
    fun `extractTokenType returns correct token type from access token`() {
        val tokenPair = jwtTokenProvider.generateTokenPair(UUID.randomUUID(), "test@example.com")

        val extractedTokenType = jwtTokenProvider.extractTokenType(tokenPair.accessToken)

        assertEquals("ACCESS", extractedTokenType)
    }

    @Test
    fun `extractTokenType returns correct token type from refresh token`() {
        val tokenPair = jwtTokenProvider.generateTokenPair(UUID.randomUUID(), "test@example.com")

        val extractedTokenType = jwtTokenProvider.extractTokenType(tokenPair.refreshToken)

        assertEquals("REFRESH", extractedTokenType)
    }

    @Test
    fun `isTokenExpired returns false for valid token`() {
        val tokenPair = jwtTokenProvider.generateTokenPair(UUID.randomUUID(), "test@example.com")

        val result = jwtTokenProvider.isTokenExpired(tokenPair.accessToken)

        assertFalse(result)
    }
}
