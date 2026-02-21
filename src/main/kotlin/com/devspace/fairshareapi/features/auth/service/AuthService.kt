package com.devspace.fairshareapi.features.auth.service

import com.devspace.fairshareapi.core.exception.InvalidCredentialsException
import com.devspace.fairshareapi.core.exception.UserNotFoundException
import com.devspace.fairshareapi.core.security.JwtTokenProvider
import com.devspace.fairshareapi.core.security.TokenPair
import com.devspace.fairshareapi.features.account.domain.User
import com.devspace.fairshareapi.features.account.dto.toSummaryDTO
import com.devspace.fairshareapi.features.account.service.UserService
import com.devspace.fairshareapi.features.auth.dto.AuthResponse
import com.devspace.fairshareapi.features.auth.dto.LoginRequest
import com.devspace.fairshareapi.features.auth.dto.RegisterRequest
import org.slf4j.LoggerFactory
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.temporal.ChronoUnit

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
            request.email.lowercase().trim(),
            request.password,
            request.displayName
        )
        return generateAndSaveAuthTokens(user)
    }

    @Transactional
    fun login(request: LoginRequest): AuthResponse {
        val user: User
        try {
            user = userService.findByEmail(request.email.lowercase().trim())
        } catch (ex: UserNotFoundException) {
            logger.debug("Login attempt failed for unknown email")
            throw InvalidCredentialsException()
        }
        validatePassword(request.password, user.passwordHash)
        return generateAndSaveAuthTokens(user)
    }

    private fun generateAndSaveAuthTokens(user: User): AuthResponse {
        val tokenPair = jwtTokenProvider.generateTokenPair(user.id!!, user.email)
        refreshTokenService.save(
            user.id!!,
            tokenPair.jti,
            tokenPair.refreshToken,
            Instant.now().plus(tokenPair.refreshExpiresIn, ChronoUnit.SECONDS)
        )
        return createAuthResponse(user, tokenPair)
    }

    private fun createAuthResponse(user: User, tokenPair: TokenPair): AuthResponse {
        return AuthResponse(
            accessToken = tokenPair.accessToken,
            refreshToken = tokenPair.refreshToken,
            expiresIn = tokenPair.accessExpiresIn,
            user = user.toSummaryDTO(),
        )
    }

    private fun validatePassword(rawPassword: String, passwordHash: String?) {
        if (!passwordEncoder.matches(rawPassword, passwordHash))
            throw InvalidCredentialsException()
    }
}
