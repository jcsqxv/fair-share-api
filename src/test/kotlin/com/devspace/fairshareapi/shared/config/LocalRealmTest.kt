package com.devspace.fairshareapi.shared.config

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import tools.jackson.databind.JsonNode
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.io.File

/** The realm the local stack imports, which the sign-in pages and the API both rely on. */
class LocalRealmTest {
    private val json = jacksonObjectMapper()
    private val realm: JsonNode = json.readTree(File("docker/keycloak/fairshare-dev-realm.json"))

    private val attributes: Map<String, JsonNode> =
        realm
            .path("components")
            .path("org.keycloak.userprofile.UserProfileProvider")
            .path(0)
            .path("config")
            .path("kc.user.profile.config")
            .path(0)
            .asString("{}")
            .let { json.readTree(it).path("attributes") }
            .associateBy { it.path("name").asString() }

    @Test
    fun `the sign-in pages use the FairShare theme and name`() {
        assertThat(realm.path("loginTheme").asString()).isEqualTo("fairshare")
        assertThat(realm.path("displayName").asString()).isEqualTo("FairShare")
    }

    @Test
    fun `people sign in with a confirmed email, can stay signed in, and can reset a password`() {
        listOf(
            "registrationAllowed",
            "registrationEmailAsUsername",
            "loginWithEmailAllowed",
            "verifyEmail",
            "rememberMe",
            "resetPasswordAllowed",
        ).forEach { assertThat(realm.path(it).asBoolean(false)).describedAs(it).isTrue() }
        assertThat(realm.path("passwordPolicy").asString()).isEqualTo("length(8)")
    }

    @Test
    fun `emailed links last long enough to be read, and no other link lasts longer`() {
        val lifetimes = realm.path("attributes")

        assertThat(lifetimes.path("actionTokenGeneratedByUserLifespan.verify-email").asString()).isEqualTo("86400")
        assertThat(lifetimes.path("actionTokenGeneratedByUserLifespan.reset-credentials").asString()).isEqualTo("3600")
        // Unset, so every other kind of link keeps Keycloak's short default
        assertThat(realm.has("actionTokenGeneratedByUserLifespan")).isFalse()
    }

    @Test
    fun `registering asks for one name, and a last name an account already has is kept`() {
        assertThat(attributes.keys).containsExactlyInAnyOrder("username", "email", "firstName", "lastName")
        assertThat(attributes.getValue("firstName").path("displayName").asString()).isEqualTo("Your name")
        assertThat(attributes.getValue("firstName").has("required")).isTrue()

        val lastName = attributes.getValue("lastName")
        assertThat(lastName.has("required")).isFalse()
        listOf("view", "edit").forEach { permission ->
            assertThat(
                lastName
                    .path("permissions")
                    .path(permission)
                    .toList()
                    .map { it.asString() },
            ).containsExactly("admin")
        }
    }

    @Test
    fun `the test users keep their names and passwords`() {
        val users = realm.path("users").associateBy { it.path("username").asString() }

        assertThat(users.keys).containsExactly("dev", "alex", "sam")
        assertThat(users.getValue("dev").path("firstName").asString()).isEqualTo("Dev")
        users.values.forEach { user ->
            assertThat(user.path("lastName").asString()).isEqualTo("User")
            assertThat(
                user
                    .path("credentials")
                    .path(0)
                    .path("value")
                    .asString(),
            ).isEqualTo("dev-password")
        }
    }
}
