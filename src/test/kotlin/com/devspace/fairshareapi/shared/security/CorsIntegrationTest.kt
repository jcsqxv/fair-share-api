package com.devspace.fairshareapi.shared.security

import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.options

/** A browser app on a configured origin can call the API; other origins can't. */
class CorsIntegrationTest : ApiSecurityTestBase() {
    @Test
    fun `a preflight from each configured origin is allowed, with the headers the API uses`() {
        listOf("http://localhost:3000", "https://app.fairshare.test").forEach { origin ->
            mockMvc
                .options("/api/v1/groups/{id}/expenses", "00000000-0000-0000-0000-000000000001") {
                    header(HttpHeaders.ORIGIN, origin)
                    header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                    header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "authorization, content-type, idempotency-key")
                }.andExpect {
                    status { isOk() }
                    header { string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, origin) }
                    header { stringValues(HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS, "GET,POST,PUT,PATCH,DELETE") }
                    header { string(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS, "authorization, content-type, idempotency-key") }
                    header { string(HttpHeaders.ACCESS_CONTROL_MAX_AGE, "3600") }
                    header { doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS) }
                }
        }
    }

    @Test
    fun `another origin is refused`() {
        mockMvc
            .options("/api/v1/groups") {
                header(HttpHeaders.ORIGIN, "https://evil.example")
                header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
            }.andExpect {
                status { isForbidden() }
                header { doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN) }
            }

        val kofi = createUser("Kofi")
        mockMvc
            .get("/api/v1/groups") {
                header(HttpHeaders.ORIGIN, "https://evil.example")
                header(HttpHeaders.AUTHORIZATION, kofi.bearer)
            }.andExpect { status { isForbidden() } }
    }

    @Test
    fun `a real request from a configured origin is answered with the CORS headers`() {
        val kofi = createUser("Kofi")

        mockMvc
            .get("/api/v1/groups") {
                header(HttpHeaders.ORIGIN, "http://localhost:3000")
                header(HttpHeaders.AUTHORIZATION, kofi.bearer)
            }.andExpect {
                status { isOk() }
                header { string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:3000") }
                header { string(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, "Retry-After, X-Request-Reference") }
            }
        // Errors carry them too, so the app can read them
        mockMvc
            .get("/api/v1/groups") { header(HttpHeaders.ORIGIN, "http://localhost:3000") }
            .andExpect {
                status { isUnauthorized() }
                header { string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:3000") }
            }
    }
}
