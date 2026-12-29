package com.devspace.fairshareapi.users.security

import com.devspace.fairshareapi.shared.countQueries
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import jakarta.persistence.EntityManagerFactory
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import java.util.UUID

/** Real requests, of which the first with a token asks the database who it belongs to. */
class KnownTokensIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var entityManagerFactory: EntityManagerFactory

    @Test
    fun `a second request with the same token runs no query for the person`() {
        val ama = createUser("Ama")

        // An address that doesn't exist, so signing in is all there is
        fun queries() =
            entityManagerFactory.countQueries {
                mockMvc.get("/api/v1/nowhere") { header("Authorization", ama.bearer) }.andExpect { status { isNotFound() } }
            }

        assertThat(queries()).isPositive()
        assertThat(queries()).isZero()
    }

    @Test
    fun `people who take turns each get their own account`() {
        val people = listOf(createUser("Ama"), createUser("Kofi"))

        repeat(3) {
            people.forEach { person ->
                account(person.bearer).andExpect {
                    status { isOk() }
                    jsonPath("$.id") { value(person.id.toString()) }
                }
            }
        }
    }

    @Test
    fun `a new token with a new name updates the name at once`() {
        val ama = createUser("Ama")
        account(ama.bearer).andExpect { jsonPath("$.displayName") { value("Ama") } }

        account(newToken(ama, name = "Ama Mensah")).andExpect { jsonPath("$.displayName") { value("Ama Mensah") } }
    }

    @Test
    fun `after a deletion the very next request is refused, from every device`() {
        val ama = createUser("Ama")
        val kofi = createUser("Kofi")
        val laptop = newToken(ama, name = "Ama")
        listOf(ama.bearer, laptop, kofi.bearer).forEach { account(it).andExpect { status { isOk() } } }

        mockMvc.delete("/api/v1/account") { header("Authorization", ama.bearer) }.andExpect { status { isOk() } }

        listOf(ama.bearer, laptop).forEach { account(it).andExpect { status { isUnauthorized() } } }
        account(kofi.bearer).andExpect { status { isOk() } }
    }

    /** Another token of the same person, as a sign-in on another device gives. */
    private fun newToken(
        person: TestUser,
        name: String,
    ): String {
        val token = "token-${UUID.randomUUID()}"
        val first = jwtDecoder.decode(person.token)
        whenever(jwtDecoder.decode(token)).thenReturn(
            Jwt
                .withTokenValue(token)
                .headers { it += first.headers }
                .claims {
                    it += first.claims
                    it["name"] = name
                }.build(),
        )
        return "Bearer $token"
    }

    private fun account(bearer: String): ResultActionsDsl = mockMvc.get("/api/v1/account") { header("Authorization", bearer) }
}
