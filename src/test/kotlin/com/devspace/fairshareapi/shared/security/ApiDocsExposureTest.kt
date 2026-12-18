package com.devspace.fairshareapi.shared.security

import org.hamcrest.Matchers.hasItems
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.springframework.test.context.TestPropertySource
import org.springframework.test.web.servlet.get
import java.io.File
import java.util.Properties

/** The OpenAPI description is off unless the dev profile enables it, and never public. */
class ApiDocsExposureTest {
    private fun mainProperties(name: String) = Properties().apply { File("src/main/resources/$name").reader().use { load(it) } }

    // src/test/resources/application.properties shadows the main file in tests,
    // so the shipped configuration is checked directly.
    @Test
    fun `shipped configuration turns api docs off and only dev turns them on`() {
        assertEquals("false", mainProperties("application.properties").getProperty("springdoc.api-docs.enabled"))
        assertNull(mainProperties("application-prod.properties").getProperty("springdoc.api-docs.enabled"))
        assertEquals("true", mainProperties("application-dev.properties").getProperty("springdoc.api-docs.enabled"))
    }

    @Nested
    @TestPropertySource(properties = ["springdoc.api-docs.enabled=false"])
    inner class WhenDisabled : ApiSecurityTestBase() {
        @Test
        fun `api docs are not served`() {
            val response =
                mockMvc
                    .get("/v3/api-docs") { header("Authorization", createUser("reader").bearer) }
                    .andReturn()
                    .response

            assertNotEquals(200, response.status)
            assertFalse(response.contentAsString.contains("\"openapi\""))
        }
    }

    @Nested
    @TestPropertySource(properties = ["springdoc.api-docs.enabled=true"])
    inner class WhenEnabled : ApiSecurityTestBase() {
        @Test
        fun `api docs require a token`() {
            mockMvc.get("/v3/api-docs").andExpect { status { isUnauthorized() } }
        }

        @Test
        fun `api docs describe the endpoints for an authenticated caller`() {
            mockMvc
                .get("/v3/api-docs") { header("Authorization", createUser("reader").bearer) }
                .andExpect {
                    status { isOk() }
                    jsonPath("$.openapi") { exists() }
                    jsonPath("$.paths['/api/v1/groups/{groupId}/expenses']") { exists() }
                }
        }

        @Test
        fun `api docs list the expense query parameters individually so scanners can fuzz them`() {
            mockMvc
                .get("/v3/api-docs") { header("Authorization", createUser("reader").bearer) }
                .andExpect {
                    status { isOk() }
                    val params = "$.paths['/api/v1/groups/{groupId}/expenses'].get.parameters[*].name"
                    jsonPath(params) { value(hasItems("sort", "page", "size", "category", "payerId")) }
                }
        }
    }
}
