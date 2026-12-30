package com.devspace.fairshareapi.users.security

import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.containsInAnyOrder
import org.junit.jupiter.api.Test
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.patch
import java.time.Instant
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** The email a sign-in token carries: missing or unusable is an invalid token, and it never takes another account's. */
class TokenEmailIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    private fun token(
        subject: String,
        email: String?,
        name: String = "Someone",
        issuedAt: Instant = Instant.now(),
        provider: String? = null,
    ): String {
        val value = "token-${UUID.randomUUID()}"
        val builder =
            Jwt
                .withTokenValue(value)
                .header("alg", "RS256")
                .subject(subject)
                .issuer("http://localhost/realms/test")
                .claim("email_verified", true)
                .claim("name", name)
                .issuedAt(issuedAt)
                .expiresAt(issuedAt.plusSeconds(300))
        email?.let { builder.claim("email", it) }
        provider?.let { builder.claim("identity_provider", it) }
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

    @Test
    fun `the old address is told once, without the new one, however many requests bring it`() {
        val ama = person("ama")
        val newEmail = "ama-new-${UUID.randomUUID()}@example.com"
        val value = token(ama.subject, newEmail)

        val statuses =
            Executors.newFixedThreadPool(6).use { pool ->
                pool.invokeAll(List(6) { Callable { account(value).andReturn().response.status } }).map { it.get() }
            }

        assertThat(statuses).containsOnly(200)
        val notice = notices(ama).single()
        assertThat(notice["recipient"]).isEqualTo(ama.email)
        assertThat(notice["subject"]).isEqualTo("Your FairShare email was changed")
        assertThat(notice["body"] as String).doesNotContain(newEmail, "ama-new")
    }

    @Test
    fun `a token from before the change doesn't bring the old email back`() {
        val ama = person("ama")
        val newEmail = "ama-new-${UUID.randomUUID()}@example.com"
        val onAnotherDevice = token(ama.subject, ama.email, issuedAt = Instant.now().minusSeconds(60))
        account(token(ama.subject, newEmail))

        account(onAnotherDevice).andExpect {
            status { isOk() }
            jsonPath("$.email") { value(newEmail) }
        }
        assertThat(notices(ama)).hasSize(1)

        // A later change back is one more change
        account(token(ama.subject, ama.email, issuedAt = Instant.now().plusSeconds(5))).andExpect {
            jsonPath("$.email") { value(ama.email) }
        }
        assertThat(notices(ama).map { it["recipient"] }).containsExactly(ama.email, newEmail)
    }

    @Test
    fun `a name chosen in FairShare stays when the email changes, and at the next request`() {
        val ama = person("ama")
        mockMvc
            .patch("/api/v1/account") {
                header("Authorization", "Bearer ${token(ama.subject, ama.email)}")
                contentType = MediaType.APPLICATION_JSON
                content = """{"displayName": "Ama from Kumasi"}"""
            }.andExpect { status { isOk() } }
        val value = token(ama.subject, "ama-new-${UUID.randomUUID()}@example.com", name = "Keycloak Name")

        repeat(2) { account(value).andExpect { jsonPath("$.displayName") { value("Ama from Kumasi") } } }
    }

    @Test
    fun `a name that was never chosen still follows the sign-in`() {
        val ama = person("ama")

        account(token(ama.subject, "ama-new-${UUID.randomUUID()}@example.com", name = "First Name"))
        account(token(ama.subject, ama.email, name = "Second Name")).andExpect { jsonPath("$.displayName") { value("Second Name") } }
    }

    @Test
    fun `someone who starts to use Google keeps their account, also with a new email`() {
        val ama = person("ama")
        val newEmail = "ama-new-${UUID.randomUUID()}@example.com"
        val withGoogle = token(ama.subject, newEmail, provider = "google")

        // The app sends several requests at once after signing in
        val statuses =
            Executors.newFixedThreadPool(6).use { pool ->
                pool.invokeAll(List(6) { Callable { account(withGoogle).andReturn().response.status } }).map { it.get() }
            }

        assertThat(statuses).containsOnly(200)
        account(withGoogle).andExpect {
            jsonPath("$.id") { value(ama.id.toString()) }
            jsonPath("$.email") { value(newEmail) }
            jsonPath("$.linkedProviders") { value(containsInAnyOrder("google", "keycloak")) }
        }
    }

    private data class Person(
        val id: UUID,
        val subject: String,
        val email: String,
    )

    /** Someone who signed in before, so their email is stored as sign-in stores it. */
    private fun person(name: String): Person {
        val subject = "sub-${UUID.randomUUID()}"
        val email = "$name-${UUID.randomUUID()}@example.com"
        account(token(subject, email, issuedAt = Instant.now().minusSeconds(120))).andExpect { status { isOk() } }
        return Person(checkNotNull(userRepository.findByEmail(email)).id, subject, email)
    }

    private fun account(token: String): ResultActionsDsl = mockMvc.get("/api/v1/account") { header("Authorization", "Bearer $token") }

    private fun notices(person: Person): List<Map<String, Any?>> =
        jdbcTemplate.queryForList(
            "SELECT * FROM email_outbox WHERE user_id = ? AND notification_type = 'EMAIL_CHANGED' ORDER BY created_at",
            person.id,
        )
}
