package com.devspace.fairshareapi.shared.deployment

import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.get

/** Probes for the host are public; nothing else of Actuator is (FS-061). */
class HealthProbesIntegrationTest : ApiSecurityTestBase() {
    @Test
    fun `liveness and readiness answer without a token`() {
        listOf("/actuator/health/liveness", "/actuator/health/readiness").forEach { path ->
            mockMvc.get(path).andExpect {
                status { isOk() }
                jsonPath("$.status") { value("UP") }
                jsonPath("$.components") { doesNotExist() }
            }
        }
    }

    @Test
    fun `other Actuator endpoints are closed`() {
        mockMvc.get("/actuator/env").andExpect { status { isUnauthorized() } }
        val kofi = createUser("Kofi")
        listOf("/actuator/env", "/actuator/beans", "/actuator/metrics").forEach { path ->
            mockMvc.get(path) { header("Authorization", kofi.bearer) }.andExpect { status { isNotFound() } }
        }
    }
}
