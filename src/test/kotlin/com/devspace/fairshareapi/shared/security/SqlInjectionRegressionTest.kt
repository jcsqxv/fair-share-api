package com.devspace.fairshareapi.shared.security

import com.devspace.fairshareapi.currencies.service.ExchangeRateService
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post

/**
 * ZAP reported boolean-based SQL injection in POST /api/v1/groups (`name`,
 * `description`). Groups are saved through JPA with bound parameters, so the
 * payloads must be stored as plain text and must not widen any query.
 */
class SqlInjectionRegressionTest : ApiSecurityTestBase() {
    // Currency lookup calls an external provider; it is not under test here.
    @MockitoBean
    lateinit var exchangeRateService: ExchangeRateService

    @Test
    fun `zap's sql injection payloads in a new group are stored as plain text`() {
        val caller = createUser("caller")
        createGroup(createUser("stranger"))
        val name = "ZAP OR 1=1"
        val description = "Zaproxy' AND '1'='2' --"

        mockMvc
            .post("/api/v1/groups") {
                header("Authorization", caller.bearer)
                contentType = MediaType.APPLICATION_JSON
                content = """{"name": "$name", "description": "$description", "currency": "USD"}"""
            }.andExpect {
                status { isCreated() }
                jsonPath("$.name") { value(name) }
                jsonPath("$.description") { value(description) }
            }

        val stored = groupRepository.findAll().filter { it.createdBy.id == caller.id }
        assertEquals(listOf(name), stored.map { it.name })
        assertEquals(listOf(description), stored.map { it.description })

        // Only the caller's own group comes back, not the stranger's.
        mockMvc
            .get("/api/v1/groups") { header("Authorization", caller.bearer) }
            .andExpect {
                status { isOk() }
                jsonPath("$.content.length()") { value(1) }
                jsonPath("$.content[0].name") { value(name) }
            }
    }
}
