package com.devspace.fairshareapi.features.auth.service

import com.devspace.fairshareapi.core.exception.InvalidCredentialsException
import com.devspace.fairshareapi.core.exception.InvalidTokenException
import com.devspace.fairshareapi.core.exception.UserNotFoundException
import com.devspace.fairshareapi.core.security.JwtTokenProvider
import com.devspace.fairshareapi.core.security.TokenPair
import com.devspace.fairshareapi.features.account.domain.User
import com.devspace.fairshareapi.features.account.dto.toSummaryDTO
import com.devspace.fairshareapi.features.account.service.UserService
import com.devspace.fairshareapi.features.auth.dto.*
import org.slf4j.LoggerFactory
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.*

@Service
class AuthService(
    private val userService: UserService,
    private val passwordEncoder: PasswordEncoder,
    private val jwtTokenProvider: JwtTokenProvider,
    private val refreshTokenService: RefreshTokenService
) {
    private val logger = LoggerFactory.getLogger(this::class.java)

    @Transactional
    fun register(request: RegisterRequest): AuthResponse {
        val user = userService.createUser(
            request.email,
            request.password,
            request.displayName
        )
        return generateAndSaveAuthTokens(user)
    }

    @Transactional
    fun login(request: LoginRequest): AuthResponse {
        val user = userService.findByEmail(request.email)
        if (user == null) {
            logger.debug("Login attempt failed for unknown email")
            throw InvalidCredentialsException()
        }
        validatePassword(request.password, user.passwordHash)
        return generateAndSaveAuthTokens(user)
    }

    @Transactional
    fun refresh(request: RefreshRequest): AuthResponse {
        validateTokenType(token = request.refreshToken, type = "REFRESH")
        val jti = jwtTokenProvider.extractJti(request.refreshToken)
        val userId = jwtTokenProvider.extractUserId(request.refreshToken)
        refreshTokenService.validate(jti, request.refreshToken)
        refreshTokenService.revoke(jti)
        val user = userService.findById(userId) ?: throw UserNotFoundException()
        return generateAndSaveAuthTokens(user)
    }

    @Transactional
    fun logout(request: LogoutRequest) {
        try {
            val jti = jwtTokenProvider.extractJti(request.refreshToken)
            refreshTokenService.revoke(jti)
        } catch (ex: Exception) {
            logger.warn("Error encountered during logout: ${ex.message}", ex)
            return
        }
    }

    private fun generateAndSaveAuthTokens(user: User): AuthResponse {
        val tokenPair = jwtTokenProvider.generateTokenPair(user.id!!, user.email)
        saveRefreshToken(user.id!!, tokenPair)
        return createAuthResponse(user, tokenPair)
    }

    private fun saveRefreshToken(userId: UUID, tokenPair: TokenPair) {
        refreshTokenService.save(
            userId,
            tokenPair.jti,
            tokenPair.refreshToken,
            Instant.now().plus(tokenPair.refreshExpiresIn, ChronoUnit.SECONDS)
        )
    }

    private fun validateTokenType(token: String, type: String) {
        val tokenType = jwtTokenProvider.extractTokenType(token)
        if (tokenType != type) {
            throw InvalidTokenException("Invalid token type")
        }
    }

    private fun createAuthResponse(user: User? = null, tokenPair: TokenPair): AuthResponse {
        return AuthResponse(
            accessToken = tokenPair.accessToken,
            refreshToken = tokenPair.refreshToken,
            expiresIn = tokenPair.accessExpiresIn,
            user = user?.toSummaryDTO(),
        )
    }

    private fun validatePassword(rawPassword: String, passwordHash: String?) {
        if (!passwordEncoder.matches(rawPassword, passwordHash))
            throw InvalidCredentialsException()
    }
}
