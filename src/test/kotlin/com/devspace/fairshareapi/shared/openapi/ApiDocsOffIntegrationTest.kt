package com.devspace.fairshareapi.shared.openapi

import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.get

/** With the default settings, as in prod, the API description and Swagger UI aren't served (FS-060). */
class ApiDocsOffIntegrationTest : ApiSecurityTestBase() {
    @Test
    fun `the API description and Swagger UI can't be reached`() {
        listOf("/v3/api-docs", "/swagger-ui/index.html").forEach { path ->
            mockMvc.get(path).andExpect { status { isUnauthorized() } }
        }
        val kofi = createUser("Kofi")
        listOf("/v3/api-docs", "/swagger-ui/index.html").forEach { path ->
            mockMvc.get(path) { header("Authorization", kofi.bearer) }.andExpect { status { isNotFound() } }
        }
    }
}
