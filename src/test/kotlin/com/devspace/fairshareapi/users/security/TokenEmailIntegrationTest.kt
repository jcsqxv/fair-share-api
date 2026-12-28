package com.devspace.fairshareapi.users.security

import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.whenever
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.test.web.servlet.get
import java.time.Instant
import java.util.UUID

/** The email a sign-in token carries: missing or unusable is an invalid token, and it never takes another account's. */
class TokenEmailIntegrationTest : ApiSecurityTestBase() {
    private fun token(
        subject: String,
        email: String?,
    ): String {
        val value = "token-${UUID.randomUUID()}"
        val builder =
            Jwt
                .withTokenValue(value)
                .header("alg", "RS256")
                .subject(subject)
                .issuer("http://localhost/realms/test")
                .claim("email_verified", true)
                .claim("name", "Someone")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
        email?.let { builder.claim("email", it) }
        whenever(jwtDecoder.decode(value)).thenReturn(builder.build())
        return value
    }

    @Test
    fun `a token without a usable email is refused with 401`() {
        listOf(null, "", "   ", "esi@example.com\u0000").forEach { email ->
            mockMvc
                .get("/api/v1/account") { header("Authorization", "Bearer ${token("sub-${UUID.randomUUID()}", email)}") }
                .andExpect { status { isUnauthorized() } }
        }
    }

    @Test
    fun `an email change that belongs to another account is not applied`() {
        val ama = createUser("Ama")
        val kofi = createUser("Kofi")
        // Stored as sign-in stores every email: lowercased
        val kofiEmail = kofi.user.email.lowercase()
        userRepository.save(userRepository.findById(kofi.id).orElseThrow().apply { email = kofiEmail })
        val amaSubject =
            ama.user.externalIdentities
                .single()
                .externalSubject

        mockMvc
            .get("/api/v1/account") { header("Authorization", "Bearer ${token(amaSubject, kofiEmail)}") }
            .andExpect {
                status { isOk() }
                jsonPath("$.email") { value(ama.user.email) }
            }
        assertThat(userRepository.findById(kofi.id).orElseThrow().email).isEqualTo(kofiEmail)
    }

    @Test
    fun `an email change to a free address is still applied`() {
        val ama = createUser("Ama")
        val amaSubject =
            ama.user.externalIdentities
                .single()
                .externalSubject
        val newEmail = "ama-new-${UUID.randomUUID()}@example.com"

        mockMvc
            .get("/api/v1/account") { header("Authorization", "Bearer ${token(amaSubject, newEmail)}") }
            .andExpect {
                status { isOk() }
                jsonPath("$.email") { value(newEmail) }
            }
    }
}
