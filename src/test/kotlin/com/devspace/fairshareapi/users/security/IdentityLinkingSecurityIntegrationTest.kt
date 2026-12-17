package com.devspace.fairshareapi.users.security

import com.devspace.fairshareapi.BaseIntegrationTest
import com.devspace.fairshareapi.users.domain.User
import com.devspace.fairshareapi.users.repository.ExternalIdentityRepository
import com.devspace.fairshareapi.users.repository.UserRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import java.time.Instant
import java.util.UUID

/**
 * Runs bearer tokens through the real security filter chain to check that an
 * unverified email can neither take over an existing account nor claim a new one.
 */
@AutoConfigureMockMvc
class IdentityLinkingSecurityIntegrationTest : BaseIntegrationTest() {
    @Autowired
    lateinit var mockMvc: MockMvc

    @Autowired
    lateinit var userRepository: UserRepository

    @Autowired
    lateinit var externalIdentityRepository: ExternalIdentityRepository

    private val provider = "keycloak"

    @Test
    fun `token with unverified email of an existing user returns 401 and links nothing`() {
        val victimEmail = uniqueEmail()
        userRepository.save(User(email = victimEmail, displayName = "Victim"))
        val subject = "attacker-${UUID.randomUUID()}"
        stubToken("attacker-token", subject, victimEmail, emailVerified = false)

        mockMvc
            .get("/api/v1/account") { header("Authorization", "Bearer attacker-token") }
            .andExpect { status { isUnauthorized() } }

        assertThat(externalIdentityRepository.findByProviderNameAndExternalSubject(provider, subject)).isNull()
    }

    @Test
    fun `token with unverified email and no matching user returns 401 and creates no user`() {
        val email = uniqueEmail()
        val subject = "attacker-${UUID.randomUUID()}"
        stubToken("squatter-token", subject, email, emailVerified = false)

        mockMvc
            .get("/api/v1/account") { header("Authorization", "Bearer squatter-token") }
            .andExpect { status { isUnauthorized() } }

        assertThat(userRepository.findByEmail(email)).isNull()
    }

    @Test
    fun `token with verified email of an existing user links and returns 200`() {
        val email = uniqueEmail()
        userRepository.save(User(email = email, displayName = "Owner"))
        val subject = "owner-${UUID.randomUUID()}"
        stubToken("owner-token", subject, email, emailVerified = true)

        mockMvc
            .get("/api/v1/account") { header("Authorization", "Bearer owner-token") }
            .andExpect {
                status { isOk() }
                jsonPath("$.email") { value(email) }
            }

        assertThat(externalIdentityRepository.findByProviderNameAndExternalSubject(provider, subject)).isNotNull()
    }

    @Test
    fun `token without a subject returns 401 and creates no user`() {
        val email = uniqueEmail()
        val jwt =
            Jwt
                .withTokenValue("no-subject-token")
                .header("alg", "RS256")
                .issuer("http://localhost/realms/test")
                .claim("email", email)
                .claim("email_verified", true)
                .claim("name", "No Subject")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .build()
        whenever(jwtDecoder.decode("no-subject-token")).thenReturn(jwt)

        mockMvc
            .get("/api/v1/account") { header("Authorization", "Bearer no-subject-token") }
            .andExpect { status { isUnauthorized() } }

        assertThat(userRepository.findByEmail(email)).isNull()
    }

    private fun stubToken(
        tokenValue: String,
        subject: String,
        email: String,
        emailVerified: Boolean,
    ) {
        val jwt =
            Jwt
                .withTokenValue(tokenValue)
                .header("alg", "RS256")
                .subject(subject)
                .issuer("http://localhost/realms/test")
                .claim("email", email)
                .claim("email_verified", emailVerified)
                .claim("name", "Test User")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .build()
        whenever(jwtDecoder.decode(tokenValue)).thenReturn(jwt)
    }

    private fun uniqueEmail() = "user-${UUID.randomUUID()}@example.com"
}
