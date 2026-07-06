package com.devspace.fairshareapi

import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.junit.jupiter.Testcontainers

@SpringBootTest
@Testcontainers
abstract class BaseIntegrationTest {
    @MockitoBean
    lateinit var jwtDecoder: JwtDecoder

    companion object {
        @ServiceConnection
        val postgresContainer: PostgreSQLContainer<*> =
            PostgreSQLContainer("postgres:16-alpine")
                .withDatabaseName("fair_share_test")
                .withUsername("testUser")
                .withPassword("testPass")

        init {
            postgresContainer.start()
        }
    }
}
