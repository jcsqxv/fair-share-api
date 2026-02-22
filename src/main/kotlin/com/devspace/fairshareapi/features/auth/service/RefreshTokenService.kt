package com.devspace.fairshareapi.features.auth.service

import com.devspace.fairshareapi.core.exception.InvalidTokenException
import com.devspace.fairshareapi.features.auth.domain.RefreshToken
import com.devspace.fairshareapi.features.auth.repository.RefreshTokenRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.security.MessageDigest
import java.time.Instant
import java.util.*

@Service
class RefreshTokenService(
    private val refreshTokenRepository: RefreshTokenRepository
) {

    private val logger = LoggerFactory.getLogger(this::class.java)

    private fun hashToken(rawToken: String): String {
        return MessageDigest.getInstance("SHA-256").digest(rawToken.toByteArray())
            .joinToString("") { "%02x".format(it) }
    }

    @Transactional
    fun save(userId: UUID, jti: UUID, rawToken: String, expiresAt: Instant): RefreshToken {
        val hashedToken = hashToken(rawToken)
        val refreshToken = RefreshToken(
            userId = userId,
            jti = jti,
            tokenHash = hashedToken,
            expiresAt = expiresAt
        )
        return refreshTokenRepository.save(refreshToken)
    }

    @Transactional(readOnly = true)
    fun validate(jti: UUID, rawToken: String): RefreshToken {
        val refreshToken = refreshTokenRepository.findByJti(jti)
        return refreshToken?.let {
            if (it.tokenHash != hashToken(rawToken) ||
                it.revokedAt != null ||
                it.expiresAt.isBefore(Instant.now())
            ) {
                throw InvalidTokenException("Invalid refresh token")
            }
            it
        } ?: throw InvalidTokenException("Invalid refresh token")
    }

    @Transactional
    fun revoke(jti: UUID) {
        val revokedTokens = refreshTokenRepository.revokeByJti(jti, Instant.now())
        if (revokedTokens == 0) throw InvalidTokenException("Refresh token already revoked")
        logger.debug("Revoked tokens: $revokedTokens")
    }

    @Transactional
    fun revokeAllByUserId(userId: UUID) {
        val revokedTokens = refreshTokenRepository.revokeAllByUserId(userId, Instant.now())
        logger.debug("Revoked tokens for User ID({}): {}", userId, revokedTokens)
    }

}
