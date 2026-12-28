package com.devspace.fairshareapi

import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer

/**
 * Full application context backed by a shared Postgres container. Extend
 * [BaseIntegrationTest] instead unless the test needs the real [org.springframework.security.oauth2.jwt.JwtDecoder].
 */
@SpringBootTest
@Testcontainers
abstract class BasePostgresTest {
    companion object {
        @ServiceConnection
        val postgresContainer: PostgreSQLContainer =
            PostgreSQLContainer("postgres:16-alpine")
                .withDatabaseName("fair_share_test")
                .withUsername("testUser")
                .withPassword("testPass")

        init {
            postgresContainer.start()
        }
    }
}
