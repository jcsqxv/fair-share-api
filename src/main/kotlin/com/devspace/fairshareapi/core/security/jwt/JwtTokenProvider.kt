package com.devspace.fairshareapi.core.security.jwt

import io.jsonwebtoken.Claims
import io.jsonwebtoken.JwtException
import io.jsonwebtoken.Jwts
import io.jsonwebtoken.security.Keys
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.util.*
import java.util.concurrent.TimeUnit
import javax.crypto.SecretKey

@Component
class JwtTokenProvider(
    @param:Value($$"${app.jwt.secret}")
    private val jwtSecret: String,

    @param:Value($$"${app.jwt.access-token-ttl-minutes}")
    private val jwtAccessTokenTTL: Long,

    @param:Value($$"${app.jwt.refresh-token-ttl-days}")
    private val jwtRefreshTokenTTL: Long

) {

    private val logger = LoggerFactory.getLogger(this::class.java)

    private fun getSigningKey(): SecretKey {
        return Keys.hmacShaKeyFor(jwtSecret.toByteArray())
    }

    fun generateAccessToken(userId: UUID, email: String): String {
        val timestamp = System.currentTimeMillis()
        return Jwts.builder()
            .subject(userId.toString())
            .claim("email", email)
            .claim("type", "ACCESS")
            .issuedAt(Date(timestamp))
            .expiration(Date(timestamp + TimeUnit.MINUTES.toMillis(jwtAccessTokenTTL)))
            .signWith(getSigningKey(), Jwts.SIG.HS256)
            .compact()
    }

    fun generateRefreshToken(userId: UUID): Pair<String, UUID> {
        val timestamp = System.currentTimeMillis()
        val jti = UUID.randomUUID()
        val token = Jwts.builder()
            .subject(userId.toString())
            .id(jti.toString())
            .claim("type", "REFRESH")
            .issuedAt(Date(timestamp))
            .expiration(Date(timestamp + TimeUnit.DAYS.toMillis(jwtRefreshTokenTTL)))
            .signWith(getSigningKey(), Jwts.SIG.HS256)
            .compact()
        return Pair(token, jti)
    }

    fun generateTokenPair(userId: UUID, email: String): TokenPair {
        val accessToken = generateAccessToken(userId, email)
        val (refreshToken, jti) = generateRefreshToken(userId)
        return TokenPair(
            accessToken = accessToken,
            refreshToken = refreshToken,
            jti = jti,
            accessExpiresIn = TimeUnit.MINUTES.toSeconds(jwtAccessTokenTTL),
            refreshExpiresIn = TimeUnit.DAYS.toSeconds(jwtRefreshTokenTTL)
        )
    }

    fun validateToken(token: String): Boolean {
        return try {
            Jwts.parser()
                .verifyWith(getSigningKey())
                .build()
                .parseSignedClaims(token)
            true
        } catch (e: JwtException) {
            logger.warn("Invalid JWT token: ${e.message}", e)
            false
        }
    }

    fun extractUserId(token: String): UUID {
        val sub = extractClaims(token).subject
        return UUID.fromString(sub)
    }

    fun extractEmail(token: String): String {
        return extractClaims(token).get("email", String::class.java)
    }

    fun extractJti(token: String): UUID {
        return UUID.fromString(extractClaims(token).id)
    }

    fun extractTokenType(token: String): String {
        return extractClaims(token).get("type", String::class.java) ?: ""
    }

    fun isTokenExpired(token: String): Boolean {
        val expiration = extractClaims(token).expiration
        return expiration < Date()
    }

    private fun extractClaims(token: String): Claims {
        return Jwts.parser()
            .verifyWith(getSigningKey())
            .build()
            .parseSignedClaims(token)
            .payload
    }
}
