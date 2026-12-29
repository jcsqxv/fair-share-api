package com.devspace.fairshareapi.shared.deployment

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.context.properties.bind.Bindable
import org.springframework.boot.context.properties.bind.Binder
import org.springframework.core.env.StandardEnvironment
import org.springframework.core.env.SystemEnvironmentPropertySource
import java.io.File

/** What the Fly files promise to the database and to visitors. CI also starts both images with these settings. */
class HostingConfigTest {
    private val api = FlyFile.settings("api")
    private val keycloak = FlyFile.settings("keycloak")

    @Test
    fun `the API uses at most 8 database connections and Keycloak 6`() {
        assertThat(api["SPRING_DATASOURCE_HIKARI_MAXIMUMPOOLSIZE"]).isEqualTo("8")
        assertThat(keycloak["KC_DB_POOL_MAX_SIZE"]).isEqualTo("6")
    }

    @Test
    fun `both check the database's certificate and its host`() {
        assertThat(api["DB_URL"]).contains("sslmode=verify-full", "sslrootcert=/etc/fairshare/db-ca.pem")
        assertThat(keycloak["KC_DB_TLS_MODE"]).isEqualTo("verify-server")
        assertThat(keycloak["KC_DB_TLS_TRUST_STORE_FILE"]).isEqualTo("/etc/fairshare/db-ca.pem")
    }

    @Test
    fun `only Fly's proxy may say who the visitor is`() {
        val trusted = Regex(api.getValue("TRUSTED_PROXIES"))

        assertThat(listOf("172.16.0.1", "172.16.26.18", "172.31.255.254")).allMatch(trusted::matches)
        assertThat(listOf("172.15.0.1", "172.32.0.1", "10.0.0.1", "127.0.0.1", "203.0.113.7", "fdaa:0:1::3", "172x16.0.1", ""))
            .noneMatch(trusted::matches)
    }

    @Test
    fun `Keycloak limits sign-ups by the visitor that Fly's proxy names`() {
        assertThat(keycloak["VISITOR_ADDRESS_HEADER"]).isEqualTo(api["SERVER_TOMCAT_REMOTEIP_REMOTEIPHEADER"]).isEqualTo("Fly-Client-IP")
        // Without these two, Keycloak would believe that header from anyone
        assertThat(keycloak["KC_PROXY_HEADERS"]).isEqualTo("xforwarded")
        assertThat(keycloak["KC_PROXY_TRUSTED_ADDRESSES"]).isEqualTo("172.16.0.0/12")
        // Mobile networks put many people behind one address
        assertThat(keycloak.getValue("SIGN_UPS_PER_HOUR").toInt()).isGreaterThanOrEqualTo(20)
    }

    @Test
    fun `the API and Keycloak agree on their addresses`() {
        assertThat(api["KEYCLOAK_ISSUER_URI"]).isEqualTo("${keycloak["KC_HOSTNAME"]}/realms/fairshare")
        assertThat(api["FRONTEND_URL"]).isEqualTo(keycloak["FRONTEND_URL"])
        assertThat(api["EMAIL_FROM"]).contains("<${keycloak["EMAIL_FROM_ADDRESS"]}>")
    }

    @Test
    fun `Spring understands the names of the API's settings`() {
        val environment = StandardEnvironment()
        environment.propertySources.replace(
            StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
            SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, api),
        )
        val settings = Binder.get(environment)

        assertThat(settings.bind("spring.datasource.hikari.maximum-pool-size", Int::class.javaObjectType).get()).isEqualTo(8)
        assertThat(settings.bind("server.tomcat.remoteip.remote-ip-header", String::class.java).get()).isEqualTo("Fly-Client-IP")
        // Without this the email password would be sent only after asking for encryption, which can be tampered with
        assertThat(settings.bind("spring.mail.properties", Bindable.mapOf(String::class.java, String::class.java)).get())
            .containsEntry("mail.smtp.ssl.enable", "true")
    }

    @Test
    fun `the Fly files, which are public, name no app, database, user or bucket`() {
        listOf("api", "keycloak").forEach { app ->
            assertThat(File("hosting/$app.fly.toml").readLines()).noneMatch { it.startsWith("app =") }
        }
        assertThat(api.keys + keycloak.keys).doesNotContain(
            "DB_HOST",
            "DB_USERNAME",
            "S3_BUCKET",
            "AWS_S3_ENDPOINT",
            "KC_DB_URL_HOST",
            "KC_DB_URL_DATABASE",
            "KC_DB_USERNAME",
            "KC_BOOTSTRAP_ADMIN_USERNAME",
        )
    }
}
