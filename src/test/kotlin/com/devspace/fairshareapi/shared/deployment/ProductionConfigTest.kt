package com.devspace.fairshareapi.shared.deployment

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.io.File
import java.util.Properties

/**
 * The prod profile starts only with its settings in the environment. The test copy of
 * application.properties shadows the shipped one, so the shipped files are read directly.
 */
class ProductionConfigTest {
    private fun shipped(name: String) = Properties().apply { File("src/main/resources/$name").reader().use { load(it) } }

    private val base = shipped("application.properties")
    private val prod = shipped("application-prod.properties")

    private fun effective(key: String): String? = prod.getProperty(key) ?: base.getProperty(key)

    @Test
    fun `every secret and address has no default in prod, so a missing one stops startup`() {
        mapOf(
            "spring.datasource.url" to "DB_URL",
            "spring.datasource.username" to "DB_USERNAME",
            "spring.datasource.password" to "DB_PASSWORD",
            "spring.security.oauth2.resourceserver.jwt.issuer-uri" to "KEYCLOAK_ISSUER_URI",
            "aws.s3.bucket" to "S3_BUCKET",
            "aws.s3.region" to "S3_REGION",
            "aws.ses.region" to "SES_REGION",
            "app.frontend.url" to "FRONTEND_URL",
            "app.api.url" to "API_URL",
            "app.email.from" to "EMAIL_FROM",
            "app.email.unsubscribe-secret" to "EMAIL_UNSUBSCRIBE_SECRET",
        ).forEach { (key, variable) ->
            assertThat(effective(key)).`as`(key).isEqualTo("\${$variable}")
        }
    }

    @Test
    fun `S3 keys and SMTP login are optional in prod, for hosts with roles and for SES`() {
        listOf(
            "aws.s3.access-key" to "S3_ACCESS_KEY",
            "aws.s3.secret-key" to "S3_SECRET_KEY",
            "spring.mail.username" to "MAIL_USERNAME",
            "spring.mail.password" to "MAIL_PASSWORD",
        ).forEach { (key, variable) ->
            assertThat(effective(key)).`as`(key).isEqualTo("\${$variable:}")
        }
    }

    @Test
    fun `tokens must name the API as their audience`() {
        assertThat(effective("spring.security.oauth2.resourceserver.jwt.audiences")).isEqualTo("\${KEYCLOAK_AUDIENCE:fairshare-api}")
    }

    @Test
    fun `prod logs JSON and shuts down gracefully`() {
        assertThat(prod.getProperty("logging.structured.format.console")).isEqualTo("ecs")
        assertThat(effective("server.shutdown")).isEqualTo("graceful")
        assertThat(effective("spring.lifecycle.timeout-per-shutdown-phase")).isEqualTo("30s")
    }

    @Test
    fun `logs leave out what a failed database row or a malformed address holds`() {
        assertThat(effective("spring.datasource.hikari.data-source-properties.logServerErrorDetail")).isEqualTo("false")
        assertThat(effective("logging.level.org.apache.coyote.http11.Http11Processor")).isEqualTo("warn")
    }

    @Test
    fun `IP addresses leave the audit log after 90 days unless set otherwise`() {
        assertThat(effective("app.audit.ip-address-days")).isEqualTo("\${AUDIT_IP_ADDRESS_DAYS:90}")
        assertThat(effective("app.scheduler.audit-ip-addresses.cron")).isEqualTo("\${AUDIT_IP_ADDRESSES_CRON:0 30 3 * * *}")
    }

    @Test
    fun `only health is exposed, without details, and probes are on`() {
        assertThat(effective("management.endpoints.web.exposure.include")).isEqualTo("health")
        assertThat(effective("management.endpoint.health.show-details")).isEqualTo("never")
        assertThat(effective("management.endpoint.health.probes.enabled")).isEqualTo("true")
    }

    @Test
    fun `the client address comes from X-Forwarded-For only through a trusted proxy`() {
        assertThat(effective("server.forward-headers-strategy")).isEqualTo("native")
        assertThat(effective("server.tomcat.remoteip.internal-proxies")).startsWith("\${TRUSTED_PROXIES:")
    }
}
