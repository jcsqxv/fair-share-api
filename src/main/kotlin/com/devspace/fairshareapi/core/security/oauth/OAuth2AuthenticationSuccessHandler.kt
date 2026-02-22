package com.devspace.fairshareapi.core.security.oauth

import com.devspace.fairshareapi.core.security.JsonResponseWriter
import com.devspace.fairshareapi.core.security.jwt.JwtTokenProvider
import com.devspace.fairshareapi.features.account.dto.UserSummaryDTO
import com.devspace.fairshareapi.features.auth.dto.AuthResponse
import com.devspace.fairshareapi.features.auth.dto.GoogleOAuth2UserInfo
import com.devspace.fairshareapi.features.auth.service.OAuth2UserService
import com.devspace.fairshareapi.features.auth.service.RefreshTokenService
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpStatus
import org.springframework.security.core.Authentication
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken
import org.springframework.security.web.authentication.SimpleUrlAuthenticationSuccessHandler
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper
import java.time.Instant
import java.time.temporal.ChronoUnit

@Component
class OAuth2AuthenticationSuccessHandler(
    private val oAuth2UserService: OAuth2UserService,
    private val jwtTokenProvider: JwtTokenProvider,
    private val refreshTokenService: RefreshTokenService,
    private val objectMapper: ObjectMapper
) : SimpleUrlAuthenticationSuccessHandler() {

    override fun onAuthenticationSuccess(
        request: HttpServletRequest,
        response: HttpServletResponse,
        authentication: Authentication
    ) {
        val oAuthToken = authentication as OAuth2AuthenticationToken
        val attributes = oAuthToken.principal?.attributes ?: throw IllegalStateException()
        val userInfo = GoogleOAuth2UserInfo(attributes)
        val oAuthUser = oAuth2UserService.processOAuth2User(userInfo)
        val tokenPair = jwtTokenProvider.generateTokenPair(oAuthUser.id!!, oAuthUser.email)
        refreshTokenService.save(
            oAuthUser.id!!,
            tokenPair.jti,
            tokenPair.refreshToken,
            Instant.now().plus(tokenPair.refreshExpiresIn, ChronoUnit.SECONDS)
        )
        val authResponse = AuthResponse(
            accessToken = tokenPair.accessToken,
            refreshToken = tokenPair.refreshToken,
            expiresIn = tokenPair.accessExpiresIn,
            user = UserSummaryDTO(oAuthUser),
        )
        JsonResponseWriter.writeSuccess(HttpStatus.OK, response, objectMapper.writeValueAsString(authResponse))
    }
}
