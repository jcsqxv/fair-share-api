package com.devspace.fairshareapi.shared.config

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import tools.jackson.databind.JsonNode
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.io.File
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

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

    private val flows: Map<String, JsonNode> =
        realm.path("authenticationFlows").toList().associateBy { it.path("alias").asString() }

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
    }

    @Test
    fun `a new password is long, isn't the email and isn't on the list built into the Keycloak image`() {
        assertThat(realm.path("passwordPolicy").asString().split(" and ")).containsExactlyInAnyOrder(
            "length(15)",
            "maxLength(128)",
            "notEmail(undefined)",
            "passwordBlacklist(common-passwords.txt)",
        )
        assertThat(File("keycloak-theme/Dockerfile").readText())
            .contains("common-passwords.txt /opt/keycloak/data/password-blacklists/")

        val common = listOf("own", "public").flatMap { File("keycloak-theme/common-passwords/$it.txt").readLines() }
        assertThat(common).allMatch { it.length in 15..128 && it == it.lowercase() }
        assertThat(common).contains("123456789012345", "qwertyuiopasdfgh", "fairshare123456", "passwordpassword")
    }

    @Test
    fun `5 wrong tries lock an account for a minute, then longer each time, but never for good`() {
        assertThat(realm.path("bruteForceProtected").asBoolean(false)).isTrue()
        assertThat(realm.path("permanentLockout").asBoolean(true)).isFalse()
        assertThat(realm.path("failureFactor").asInt(0)).isEqualTo(5)
        // Each wrong try after the fifth adds a minute
        assertThat(realm.path("bruteForceStrategy").asString()).isEqualTo("LINEAR")
        assertThat(realm.path("waitIncrementSeconds").asInt(0)).isEqualTo(60)
        assertThat(realm.path("maxFailureWaitSeconds").asInt(0)).isEqualTo(900)
        // Off: it would lock after only 2 tries within the same second
        assertThat(realm.path("quickLoginCheckMilliSeconds").asInt(-1)).isEqualTo(0)
    }

    @Test
    fun `2 minutes pass between two confirmation emails and between two reset emails`() {
        val actions = realm.path("requiredActions").toList().associateBy { it.path("alias").asString() }
        assertThat(
            actions
                .getValue("VERIFY_EMAIL")
                .path("config")
                .path("emailResendCooldownSeconds")
                .asString(),
        ).isEqualTo("120")

        val reset = flows.getValue("reset credentials").path("authenticationExecutions").toList()
        val email = reset.single { it.path("authenticator").asString() == "reset-credential-email" }
        val config =
            realm.path("authenticatorConfig").toList().single {
                it.path("alias").asString() == email.path("authenticatorConfig").asString()
            }
        assertThat(config.path("config").path("emailResendCooldownSeconds").asString()).isEqualTo("120")
    }

    @Test
    fun `listing actions and flows keeps all of Keycloak's own, which it would otherwise not create`() {
        assertThat(realm.path("requiredActions").toList().map { it.path("alias").asString() })
            .containsExactlyInAnyOrder(
                "CONFIGURE_RECOVERY_AUTHN_CODES",
                "CONFIGURE_TOTP",
                "TERMS_AND_CONDITIONS",
                "UPDATE_EMAIL",
                "UPDATE_PASSWORD",
                "UPDATE_PROFILE",
                "VERIFY_EMAIL",
                "VERIFY_PROFILE",
                "delete_account",
                "delete_credential",
                "idp_link",
                "update_user_locale",
                "webauthn-register",
                "webauthn-register-passwordless",
            )
        assertThat(flows.keys).hasSize(21).contains(
            "browser",
            "registration",
            "direct grant",
            "reset credentials",
            "clients",
            "first broker login",
            "docker auth",
        )
        // Every flow that another one runs is listed too
        val used = flows.values.flatMap { it.path("authenticationExecutions").toList() }
        assertThat(flows.keys).containsAll(used.mapNotNull { it.path("flowAlias").asString(null) })
    }

    @Test
    fun `sign-in and admin events are saved for 90 days, without what an admin sent`() {
        val ninetyDays = 90 * 24 * 60 * 60

        assertThat(realm.path("eventsEnabled").asBoolean(false)).isTrue()
        assertThat(realm.path("eventsExpiration").asInt(0)).isEqualTo(ninetyDays)
        assertThat(realm.path("enabledEventTypes").toList().map { it.asString() }).contains(
            "LOGIN",
            "LOGIN_ERROR",
            "REGISTER",
            "SEND_RESET_PASSWORD",
            "RESET_PASSWORD",
            "UPDATE_PASSWORD",
        )

        assertThat(realm.path("adminEventsEnabled").asBoolean(false)).isTrue()
        // Keycloak has no field for this one, only an attribute
        assertThat(realm.path("attributes").path("adminEventsExpiration").asString()).isEqualTo("$ninetyDays")
        // The details can hold personal data
        assertThat(realm.path("adminEventsDetailsEnabled").asBoolean(true)).isFalse()
    }

    @Test
    fun `a new person has 30 minutes to choose a password`() {
        assertThat(realm.path("accessCodeLifespanUserAction").asInt(0)).isEqualTo(1800)
    }

    @Test
    fun `emailed links last long enough to be read, and no other link lasts longer`() {
        val lifetimes = realm.path("attributes")

        assertThat(lifetimes.path("actionTokenGeneratedByUserLifespan.verify-email").asString()).isEqualTo("86400")
        // Confirming a new email is no different from confirming the first one
        assertThat(lifetimes.path("actionTokenGeneratedByUserLifespan.update-email").asString()).isEqualTo("86400")
        assertThat(lifetimes.path("actionTokenGeneratedByUserLifespan.reset-credentials").asString()).isEqualTo("3600")
        // Unset, so every other kind of link keeps Keycloak's short default
        assertThat(realm.has("actionTokenGeneratedByUserLifespan")).isFalse()
    }

    @Test
    fun `a signed-in person can change their email and password`() {
        val actions = realm.path("requiredActions").toList().associateBy { it.path("alias").asString() }

        listOf("UPDATE_EMAIL", "UPDATE_PASSWORD").forEach {
            assertThat(actions.getValue(it).path("enabled").asBoolean(false)).describedAs(it).isTrue()
        }
        // On, a new email has to be confirmed before it takes the old one's place
        assertThat(realm.path("verifyEmail").asBoolean(false)).isTrue()
    }

    @Test
    fun `everyone may delete their sign-in, and nobody is asked to without choosing it`() {
        val action = realm.path("requiredActions").single { it.path("alias").asString() == "delete_account" }
        assertThat(action.path("enabled").asBoolean(false)).isTrue()
        assertThat(action.path("defaultAction").asBoolean(true)).isFalse()

        val defaultRole = realm.path("defaultRole").path("name").asString()
        val everyone = realm.path("roles").path("realm").single { it.path("name").asString() == defaultRole }
        val accountRoles = everyone.path("composites").path("client").path("account")
        assertThat(accountRoles.toList().map { it.asString() }).containsExactly("delete-account")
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
            // Hashed, as Keycloak refuses to import a plain password that its own policy doesn't allow
            val credential = user.path("credentials").path(0)
            val secret = json.readTree(credential.path("secretData").asString())
            val hashing = json.readTree(credential.path("credentialData").asString())
            assertThat(hashing.path("algorithm").asString()).isEqualTo("pbkdf2-sha512")
            assertThat(secret.path("value").asString()).isEqualTo(
                hash("dev-password", secret.path("salt").asString(), hashing.path("hashIterations").asInt()),
            )
        }
    }

    private fun hash(
        password: String,
        salt: String,
        iterations: Int,
    ): String {
        val spec = PBEKeySpec(password.toCharArray(), Base64.getDecoder().decode(salt), iterations, 512)
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA512").generateSecret(spec)
        return Base64.getEncoder().encodeToString(key.encoded)
    }
}
