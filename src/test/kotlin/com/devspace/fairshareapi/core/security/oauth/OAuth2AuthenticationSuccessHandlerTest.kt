package com.devspace.fairshareapi.core.security.oauth

import com.devspace.fairshareapi.core.security.jwt.JwtTokenProvider
import com.devspace.fairshareapi.core.security.jwt.TokenPair
import com.devspace.fairshareapi.features.account.domain.User
import com.devspace.fairshareapi.features.auth.dto.GoogleOAuth2UserInfo
import com.devspace.fairshareapi.features.auth.service.OAuth2UserService
import com.devspace.fairshareapi.features.auth.service.RefreshTokenService
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.*
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken
import org.springframework.security.oauth2.core.user.DefaultOAuth2User
import tools.jackson.databind.ObjectMapper
import java.io.PrintWriter
import java.io.StringWriter
import java.util.*

class OAuth2AuthenticationSuccessHandlerTest {

    private val oAuth2UserService: OAuth2UserService = mock()
    private val jwtTokenProvider: JwtTokenProvider = mock()
    private val refreshTokenService: RefreshTokenService = mock()
    private val objectMapper: ObjectMapper = mock()
    private lateinit var handler: OAuth2AuthenticationSuccessHandler

    private val request: HttpServletRequest = mock()
    private val response: HttpServletResponse = mock()
    private val writer = StringWriter()

    @BeforeEach
    fun setup() {
        handler = OAuth2AuthenticationSuccessHandler(oAuth2UserService, jwtTokenProvider, refreshTokenService, objectMapper)
        whenever(response.writer).thenReturn(PrintWriter(writer))
    }

    @Test
    fun `onAuthenticationSuccess generates tokens and writes auth response`() {
        val userId = UUID.randomUUID()
        val user = buildUser(userId)
        val tokenPair = buildTokenPair()
        val authentication = buildOAuth2Authentication()

        whenever(oAuth2UserService.processOAuth2User(any<GoogleOAuth2UserInfo>())).thenReturn(user)
        whenever(jwtTokenProvider.generateTokenPair(eq(userId), eq(user.email))).thenReturn(tokenPair)
        whenever(objectMapper.writeValueAsString(any())).thenReturn("{}")

        handler.onAuthenticationSuccess(request, response, authentication)

        verify(response).status = 200
        verify(response).contentType = "application/json"
        verify(refreshTokenService).save(eq(userId), eq(tokenPair.jti), eq(tokenPair.refreshToken), any())
    }

    private fun buildUser(id: UUID = UUID.randomUUID()) = User(
        id = id,
        email = "test@example.com",
        displayName = "Test User"
    )

    private fun buildTokenPair() = TokenPair(
        accessToken = "access-token",
        refreshToken = "refresh-token",
        jti = UUID.randomUUID(),
        accessExpiresIn = 900L,
        refreshExpiresIn = 2592000L
    )

    private fun buildOAuth2Authentication(): OAuth2AuthenticationToken {
        val attributes = mapOf(
            "sub" to "google-user-id-123",
            "email" to "test@example.com",
            "name" to "Test User",
            "picture" to "https://example.com/avatar.jpg"
        )
        val principal = DefaultOAuth2User(emptyList(), attributes, "sub")
        return OAuth2AuthenticationToken(principal, emptyList(), "google")
    }
}
