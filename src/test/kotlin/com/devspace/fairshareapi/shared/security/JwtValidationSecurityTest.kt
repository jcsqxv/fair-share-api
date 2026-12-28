package com.devspace.fairshareapi.shared.security

import com.devspace.fairshareapi.BasePostgresTest
import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.crypto.RSASSASigner
import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.RSAKey
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.time.Instant
import java.util.Date
import java.util.Properties
import java.util.UUID

/**
 * Runs bearer tokens through the real [org.springframework.security.oauth2.jwt.JwtDecoder],
 * configured exactly as in production: from `issuer-uri` alone. A local HTTP
 * server stands in for Keycloak and serves the issuer's OIDC discovery document
 * and public key set, so discovery, key lookup, signature, expiry and issuer
 * checks all run through Spring Boot's own auto-configuration. The signing key
 * is generated per run and never written to disk.
 */
@AutoConfigureMockMvc
class JwtValidationSecurityTest : BasePostgresTest() {
    @Autowired
    lateinit var mockMvc: MockMvc

    companion object {
        private const val AUDIENCES = "spring.security.oauth2.resourceserver.jwt.audiences"

        private val shippedAudiences: String =
            Properties()
                .apply { File("src/main/resources/application.properties").reader().use { load(it) } }
                .getProperty(AUDIENCES) ?: ""
        private val signingKey: RSAKey = RSAKeyGenerator(2048).keyID("test-key").generate()

        // Same key ID as the real key, so only the signature can tell them apart.
        private val otherKey: RSAKey = RSAKeyGenerator(2048).keyID("test-key").generate()

        private val issuerServer: HttpServer =
            HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply { start() }
        private val issuer = "http://localhost:${issuerServer.address.port}/realms/fairshare-dev"

        init {
            issuerServer.serveJson("/realms/fairshare-dev/.well-known/openid-configuration") {
                """{"issuer": "$issuer", "jwks_uri": "$issuer/protocol/openid-connect/certs",
                   "subject_types_supported": ["public"], "id_token_signing_alg_values_supported": ["RS256"]}"""
            }
            issuerServer.serveJson("/realms/fairshare-dev/protocol/openid-connect/certs") {
                JWKSet(signingKey.toPublicJWK()).toString()
            }
        }

        private fun HttpServer.serveJson(
            path: String,
            body: () -> String,
        ) {
            createContext(path) { exchange ->
                val bytes = body().toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
        }

        @JvmStatic
        @DynamicPropertySource
        fun jwtProperties(registry: DynamicPropertyRegistry) {
            registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri") { issuer }
            // The shipped setting, placeholder and all: the test copy of application.properties shadows it
            registry.add(AUDIENCES) { shippedAudiences }
        }
    }

    @Test
    fun `valid token is accepted`() {
        mockMvc
            .get("/api/v1/account") { header("Authorization", "Bearer ${token()}") }
            .andExpect { status { isOk() } }
    }

    @Test
    fun `request without a token returns 401`() {
        mockMvc
            .get("/api/v1/account")
            .andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `expired token returns 401`() {
        val expired = token(expiresAt = Instant.now().minusSeconds(300), issuedAt = Instant.now().minusSeconds(600))

        mockMvc
            .get("/api/v1/account") { header("Authorization", "Bearer $expired") }
            .andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `token from another issuer returns 401`() {
        val foreign = token(issuer = "https://attacker.test/realms/fairshare-dev")

        mockMvc
            .get("/api/v1/account") { header("Authorization", "Bearer $foreign") }
            .andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `token signed with another key returns 401`() {
        val forged = token(key = otherKey)

        mockMvc
            .get("/api/v1/account") { header("Authorization", "Bearer $forged") }
            .andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `token without an audience returns 401`() {
        mockMvc
            .get("/api/v1/account") { header("Authorization", "Bearer ${token(audience = emptyList())}") }
            .andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `token issued for another client of the realm returns 401`() {
        mockMvc
            .get("/api/v1/account") { header("Authorization", "Bearer ${token(audience = listOf("account", "other-app"))}") }
            .andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `token naming the API among other audiences is accepted`() {
        mockMvc
            .get("/api/v1/account") { header("Authorization", "Bearer ${token(audience = listOf("account", "fairshare-api"))}") }
            .andExpect { status { isOk() } }
    }

    @Test
    fun `malformed token returns 401`() {
        mockMvc
            .get("/api/v1/account") { header("Authorization", "Bearer not-a-jwt") }
            .andExpect { status { isUnauthorized() } }
    }

    private fun token(
        issuer: String = Companion.issuer,
        issuedAt: Instant = Instant.now(),
        expiresAt: Instant = Instant.now().plusSeconds(300),
        key: RSAKey = signingKey,
        audience: List<String> = listOf("fairshare-api"),
    ): String {
        val claims =
            JWTClaimsSet
                .Builder()
                .issuer(issuer)
                .subject("sub-${UUID.randomUUID()}")
                .issueTime(Date.from(issuedAt))
                .expirationTime(Date.from(expiresAt))
                .claim("email", "user-${UUID.randomUUID()}@example.com")
                .claim("email_verified", true)
                .claim("name", "Token Test")
                .audience(audience)
                .build()
        val jwt = SignedJWT(JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.keyID).build(), claims)
        jwt.sign(RSASSASigner(key))
        return jwt.serialize()
    }
}
