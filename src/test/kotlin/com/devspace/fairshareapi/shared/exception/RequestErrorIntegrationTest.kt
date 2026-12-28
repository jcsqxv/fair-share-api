package com.devspace.fairshareapi.shared.exception

import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import java.time.LocalDate

/** Unreadable bodies, unknown paths and wrong methods, through the real security chain. */
class RequestErrorIntegrationTest : ApiSecurityTestBase() {
    @Test
    fun `adding an expense without a split type names the missing field`() {
        val ama = createUser("Ama")
        val group = createGroup(ama)

        mockMvc
            .post("/api/v1/groups/${group.id}/expenses") {
                header("Authorization", ama.bearer)
                contentType = MediaType.APPLICATION_JSON
                content =
                    """
                    {
                      "title": "Dinner",
                      "amount": 900,
                      "expenseDate": "${LocalDate.now()}",
                      "payers": [{"userId": "${ama.id}"}],
                      "splits": [{"userId": "${ama.id}"}]
                    }
                    """.trimIndent()
            }.andExpect {
                status { isBadRequest() }
                jsonPath("$.error.code") { value("VALIDATION_ERROR") }
                jsonPath("$.error.details[0].field") { value("splitType") }
            }
    }

    @Test
    fun `a signed-in request to an unknown path returns 404`() {
        val ama = createUser("Ama")

        mockMvc
            .get("/api/v1/nowhere") { header("Authorization", ama.bearer) }
            .andExpect {
                status { isNotFound() }
                jsonPath("$.error.code") { value("NOT_FOUND") }
            }
    }

    @Test
    fun `an unknown path without a token still returns 401`() {
        mockMvc.get("/api/v1/nowhere").andExpect { status { isUnauthorized() } }
    }
}
