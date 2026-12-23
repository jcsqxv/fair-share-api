package com.devspace.fairshareapi.expenses.controller

import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import com.jayway.jsonpath.JsonPath
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.containsString
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import java.time.LocalDate
import java.util.UUID

/** Receipts are stored as storage keys and shown as fresh presigned links; requests can't set them (FS-057). */
class ReceiptKeyIntegrationTest : ApiSecurityTestBase() {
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
    fun `a receipt link sent when adding an expense is ignored`() {
        addExpense(receiptUrl = "https://tracker.example/pixel.png").andExpect {
            status { isCreated() }
            jsonPath("$.receiptUrl") { value(null) }
        }
        assertThat(receiptKeys()).containsOnlyNulls()
    }

    @Test
    fun `a stored receipt is shown as a presigned link in the detail and the list`() {
        val id = expenseId(addExpense())
        val key = "receipts/${group.id}/${UUID.randomUUID()}.jpg"
        jdbcTemplate.update("UPDATE expenses SET receipt_key = ? WHERE id = ?", key, id)

        mockMvc
            .get("/api/v1/groups/${group.id}/expenses/$id") { header("Authorization", ama.bearer) }
            .andExpect {
                jsonPath("$.receiptUrl", containsString(key))
                jsonPath("$.receiptUrl", containsString("X-Amz-Signature"))
            }
        mockMvc
            .get("/api/v1/groups/${group.id}/expenses") { header("Authorization", ama.bearer) }
            .andExpect { jsonPath("$.content[0].receiptUrl", containsString("X-Amz-Signature")) }
    }

    @Test
    fun `editing an expense keeps its receipt, and a receipt link in the edit is ignored`() {
        val id = expenseId(addExpense())
        val key = "receipts/${group.id}/${UUID.randomUUID()}.png"
        jdbcTemplate.update("UPDATE expenses SET receipt_key = ? WHERE id = ?", key, id)

        mockMvc
            .put("/api/v1/groups/${group.id}/expenses/$id") {
                header("Authorization", ama.bearer)
                contentType = MediaType.APPLICATION_JSON
                content = body(title = "Lunch", receiptUrl = "https://tracker.example/pixel.png")
            }.andExpect {
                status { isOk() }
                jsonPath("$.receiptUrl", containsString(key))
            }
        assertThat(receiptKeys()).containsExactly(key)
    }

    private fun body(
        title: String = "Dinner",
        receiptUrl: String? = null,
    ): String {
        val receipt = receiptUrl?.let { "\"receiptUrl\": \"$it\"," } ?: ""
        return """
            {
              "title": "$title",
              "amount": 900,
              $receipt
              "payers": [{"userId": "${ama.id}"}],
              "expenseDate": "${LocalDate.now()}",
              "splitType": "EQUAL",
              "splits": [{"userId": "${ama.id}"}]
            }
            """.trimIndent()
    }

    private fun addExpense(receiptUrl: String? = null) =
        mockMvc.post("/api/v1/groups/${group.id}/expenses") {
            header("Authorization", ama.bearer)
            contentType = MediaType.APPLICATION_JSON
            content = body(receiptUrl = receiptUrl)
        }

    private fun expenseId(result: org.springframework.test.web.servlet.ResultActionsDsl): UUID =
        UUID.fromString(
            JsonPath.read(
                result
                    .andReturn()
                    .response.contentAsString,
                "$.id",
            ),
        )

    private fun receiptKeys(): List<String?> =
        jdbcTemplate.queryForList("SELECT receipt_key FROM expenses WHERE group_id = ?", String::class.java, group.id)
}
