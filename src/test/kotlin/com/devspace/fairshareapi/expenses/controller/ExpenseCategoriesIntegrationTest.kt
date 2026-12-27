package com.devspace.fairshareapi.expenses.controller

import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import com.jayway.jsonpath.JsonPath
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import java.time.LocalDate
import java.util.UUID

/** How an expense's category is saved. */
class ExpenseCategoriesIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    private lateinit var ama: TestUser
    private lateinit var group: Group

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        group = createGroup(ama)
    }

    @Test
    fun `a blank category is saved as none, when adding and when editing`() {
        listOf("", "   ").forEach { blank ->
            assertThat(storedCategory(addExpense(blank))).isNull()

            val edited = addExpense("Food")
            mockMvc
                .put("/api/v1/groups/${group.id}/expenses/$edited") {
                    header("Authorization", ama.bearer)
                    contentType = MediaType.APPLICATION_JSON
                    content = body(blank)
                }.andExpect {
                    status { isOk() }
                    jsonPath("$.category") { value(null) }
                }
            assertThat(storedCategory(edited)).isNull()
        }
    }

    private fun addExpense(
        category: String?,
        group: Group = this.group,
    ): UUID {
        val response =
            mockMvc
                .post("/api/v1/groups/${group.id}/expenses") {
                    header("Authorization", ama.bearer)
                    contentType = MediaType.APPLICATION_JSON
                    content = body(category)
                }.andExpect { status { isCreated() } }
                .andReturn()
                .response.contentAsString
        return UUID.fromString(JsonPath.read(response, "$.id"))
    }

    private fun body(category: String?) =
        """
        {"title": "Dinner", "amount": 900, "payers": [{"userId": "${ama.id}"}], "expenseDate": "${LocalDate.now()}",
         "category": ${category?.let { "\"$it\"" }}, "splitType": "EQUAL", "splits": [{"userId": "${ama.id}"}]}
        """.trimIndent()

    private fun storedCategory(expenseId: UUID): String? =
        jdbcTemplate.queryForList("SELECT category FROM expenses WHERE id = ?", expenseId).single()["category"] as String?
}
