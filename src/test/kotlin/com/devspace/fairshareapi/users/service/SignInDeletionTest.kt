package com.devspace.fairshareapi.users.service

import com.devspace.fairshareapi.users.service.FakeKeycloak.Companion.GONE
import com.devspace.fairshareapi.users.service.FakeKeycloak.Companion.TOO_SLOW
import com.devspace.fairshareapi.users.service.FakeKeycloak.Companion.answering
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import java.io.File
import java.time.Duration
import java.util.Properties
import kotlin.system.measureTimeMillis

@ExtendWith(OutputCaptureExtension::class)
class SignInDeletionTest {
    private val keycloak = FakeKeycloak()
    private val signIns = SignInDeletion(keycloak.url, Duration.ofSeconds(1))

    @AfterEach
    fun stop() = keycloak.stop()

    @Test
    fun `asks once, with the person's own token`() {
        assertThat(signIns.delete("their-token")).isTrue()

        assertThat(keycloak.requests).containsExactly("DELETE Bearer their-token")
    }

    @ParameterizedTest
    @ValueSource(ints = [200, 302, 401, 403, 404, 409])
    fun `only 204 means that it's gone, and a refusal isn't asked again`(status: Int) {
        keycloak.answers =
            listOf({
                it.responseHeaders.add("Location", keycloak.url)
                status
            }, GONE)

        assertThat(signIns.delete("their-token")).isFalse()

        assertThat(keycloak.requests).hasSize(1)
    }

    @Test
    fun `an error or no answer in time gets one more try`() {
        listOf(answering(500), TOO_SLOW).forEach { first ->
            keycloak.reset()
            keycloak.answers = listOf(first, GONE)

            assertThat(signIns.delete("their-token")).isTrue()
            assertThat(keycloak.requests).hasSize(2)
        }
    }

    @Test
    fun `a slow Keycloak is given up after two tries, and the token isn't logged`(output: CapturedOutput) {
        keycloak.answers = listOf(TOO_SLOW)

        val time = measureTimeMillis { assertThat(signIns.delete("their-token")).isFalse() }

        assertThat(time).isLessThan(4_000)
        assertThat(keycloak.requests).hasSize(2)
        assertThat(output.all).contains("Keycloak didn't delete a sign-in").doesNotContain("their-token")
    }

    @Test
    fun `a Keycloak that is off means no`() {
        keycloak.stop()

        assertThat(signIns.delete("their-token")).isFalse()
    }

    @Test
    fun `the address follows from the realm the tokens come from`() {
        val shipped = Properties().apply { File("src/main/resources/application.properties").reader().use { load(it) } }

        assertThat(shipped.getProperty("app.account-deletion.sign-in-url"))
            .isEqualTo($$"${KEYCLOAK_SIGN_IN_URL:${spring.security.oauth2.resourceserver.jwt.issuer-uri}/fairshare-sign-in}")
    }
}
