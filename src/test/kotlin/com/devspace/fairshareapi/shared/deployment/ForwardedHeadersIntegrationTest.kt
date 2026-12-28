package com.devspace.fairshareapi.shared.deployment

import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.jdbc.core.JdbcTemplate
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.UUID

/**
 * On a real server, X-Forwarded-For gives the client's address only when the request comes from a
 * trusted proxy; otherwise anyone could fake it to dodge the per-address limit or the audit log.
 * The tests send from 127.0.0.1, which is trusted by default.
 */
class ForwardedHeadersIntegrationTest {
    abstract class OnRealServer : ApiSecurityTestBase() {
        @LocalServerPort
        var port: Int = 0

        @Autowired
        lateinit var jdbcTemplate: JdbcTemplate

        /** Renames a group with X-Forwarded-For set, and returns the address its audit entry recorded. */
        fun recordedAddress(
            forwardedFor: String,
            vararg otherHeaders: String,
        ): String? {
            val kofi = createUser("Kofi")
            val group = createGroup(kofi)
            val response =
                HttpClient.newHttpClient().send(
                    HttpRequest
                        .newBuilder(URI.create("http://127.0.0.1:$port/api/v1/groups/${group.id}"))
                        .header("Authorization", kofi.bearer)
                        .header("Content-Type", "application/json")
                        .header("X-Forwarded-For", forwardedFor)
                        .apply { if (otherHeaders.isNotEmpty()) headers(*otherHeaders) }
                        .method("PATCH", HttpRequest.BodyPublishers.ofString("""{"name": "Renamed ${UUID.randomUUID()}"}"""))
                        .build(),
                    HttpResponse.BodyHandlers.ofString(),
                )
            assertThat(response.statusCode()).`as`(response.body()).isEqualTo(200)
            return jdbcTemplate.queryForObject(
                "SELECT ip_address FROM audit_logs WHERE resource_id = ? AND action = 'GROUP_UPDATED'",
                String::class.java,
                group.id,
            )
        }
    }

    @Nested
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
    inner class ThroughATrustedProxy : OnRealServer() {
        @Test
        fun `the forwarded client address is used`() {
            assertThat(recordedAddress("203.0.113.7")).isEqualTo("203.0.113.7")
        }
    }

    @Nested
    @SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = ["server.tomcat.remoteip.internal-proxies=10\\.1\\.2\\.3"],
    )
    inner class FromAnyoneElse : OnRealServer() {
        @Test
        fun `a forwarded address is ignored`() {
            assertThat(recordedAddress("203.0.113.7")).isEqualTo("127.0.0.1")
        }
    }

    /** As hosted: Fly's proxy adds its own header, and leaves what the visitor sent in X-Forwarded-For. */
    @Nested
    @SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = ["server.tomcat.remoteip.remote-ip-header=Fly-Client-IP"],
    )
    inner class BehindFly : OnRealServer() {
        @Test
        fun `the hosted API reads this header`() {
            assertThat(FlyFile.settings("api")["SERVER_TOMCAT_REMOTEIP_REMOTEIPHEADER"]).isEqualTo("Fly-Client-IP")
        }

        @Test
        fun `a made-up X-Forwarded-For isn't believed`() {
            assertThat(recordedAddress("203.0.113.7, 66.241.124.1", "Fly-Client-IP", "198.51.100.4")).isEqualTo("198.51.100.4")
        }

        @Test
        fun `without Fly's header the forwarded address is still ignored`() {
            assertThat(recordedAddress("203.0.113.7")).isEqualTo("127.0.0.1")
        }
    }
}
