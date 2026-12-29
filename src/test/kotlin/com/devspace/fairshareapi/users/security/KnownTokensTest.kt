package com.devspace.fairshareapi.users.security

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException
import java.util.UUID

/** Who a token belongs to is remembered, but never for the wrong person or a deleted one. */
class KnownTokensTest {
    private val tokens = KnownTokens()
    private val ama = UserPrincipal(UUID.randomUUID(), "ama@example.com")
    private val kofi = UserPrincipal(UUID.randomUUID(), "kofi@example.com")

    @Test
    fun `each token gives its own person, looked up once`() {
        var lookups = 0

        fun personOf(
            token: String,
            person: UserPrincipal,
        ) = tokens.personOf(token) { person.also { lookups++ } }

        repeat(3) {
            assertThat(personOf("ama's", ama)).isSameAs(ama)
            assertThat(personOf("kofi's", kofi)).isSameAs(kofi)
        }

        assertThat(lookups).isEqualTo(2)
    }

    @Test
    fun `a refused token is looked up again`() {
        assertThrows<InvalidBearerTokenException> { tokens.personOf("ama's", ::refuse) }

        assertThat(tokens.personOf("ama's") { ama }).isSameAs(ama)
    }

    @Test
    fun `a deleted person's tokens are all looked up again, and nobody else's`() {
        listOf("phone", "laptop").forEach { token -> tokens.personOf(token) { ama } }
        tokens.personOf("kofi's") { kofi }

        tokens.forget(ama.getUserId())

        listOf("phone", "laptop").forEach { token -> assertThrows<InvalidBearerTokenException> { tokens.personOf(token, ::refuse) } }
        assertThat(tokens.personOf("kofi's", ::refuse)).isSameAs(kofi)
    }

    @Test
    fun `a request that looked the person up just before the deletion doesn't bring them back`() {
        tokens.personOf("ama's") { ama.also { tokens.forget(ama.getUserId()) } }

        assertThrows<InvalidBearerTokenException> { tokens.personOf("ama's", ::refuse) }
    }

    private fun refuse(): UserPrincipal = throw InvalidBearerTokenException("This account was deleted")
}
