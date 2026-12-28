package com.devspace.fairshareapi.shared.config

import com.devspace.fairshareapi.shared.deployment.FlyFile
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import tools.jackson.databind.node.ObjectNode
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.io.File

/**
 * The hosted realm is the local one, which LocalRealmTest covers, except for the differences written out here.
 * A setting added to only one of the two files fails this test.
 */
class HostedRealmTest {
    private val json = jacksonObjectMapper()

    private fun realm(path: String) = json.readTree(File(path)) as ObjectNode

    private val hosted = realm("keycloak-theme/production/fairshare-realm.json")

    @Test
    fun `the hosted realm differs from the local one only where it must`() {
        val expected = realm("docker/keycloak/fairshare-dev-realm.json")
        expected.put("realm", "fairshare")
        expected.put("sslRequired", "all")
        expected.remove("users")
        expected.replace(
            "smtpServer",
            json.readTree(
                $$"""
                {
                  "host": "${SMTP_HOST}",
                  "port": "465",
                  "ssl": "true",
                  "auth": "true",
                  "user": "resend",
                  "password": "${SMTP_PASSWORD}",
                  "from": "${EMAIL_FROM_ADDRESS}",
                  "fromDisplayName": "FairShare"
                }
                """,
            ),
        )
        assertThat(expected.path("clients").size()).isEqualTo(1)
        val client = expected.path("clients").path(0) as ObjectNode
        client.put("name", "FairShare")
        client.put("baseUrl", $$"${FRONTEND_URL}/")
        client.put("directAccessGrantsEnabled", false)
        client.replace("redirectUris", json.readTree($$"""["${FRONTEND_URL}/*"]"""))
        client.replace("webOrigins", json.readTree($$"""["${FRONTEND_URL}"]"""))

        assertThat(hosted.toPrettyString()).isEqualTo(sameOrder(expected, hosted).toPrettyString())
        assertThat(hosted).isEqualTo(expected)
    }

    @Test
    fun `its addresses come from Keycloak's Fly file, and the app's is the only one it accepts`() {
        val settings = FlyFile.settings("keycloak")
        assertThat(settings["FRONTEND_URL"]).isEqualTo("https://fairshare.palmcircuit.com")

        val used = Regex("""\$\{([A-Z_]+)}""").findAll(hosted.toString()).map { it.groupValues[1] }.toSet()
        // The password is a secret, so it isn't in the file
        assertThat(used - settings.keys).containsExactly("SMTP_PASSWORD")
    }

    /** [realm] with its top-level settings in [like]'s order, so that a failure shows only what differs. */
    private fun sameOrder(
        realm: ObjectNode,
        like: ObjectNode,
    ): ObjectNode {
        val names = like.propertyNames().filter(realm::has) + realm.propertyNames().filterNot(like::has)
        return json.createObjectNode().apply { names.forEach { set(it, realm.get(it)) } }
    }
}
