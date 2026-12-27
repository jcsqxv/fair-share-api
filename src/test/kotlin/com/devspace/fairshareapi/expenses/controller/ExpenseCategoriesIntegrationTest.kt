package com.devspace.fairshareapi.expenses.controller

import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.groups.domain.GroupStatus
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import com.jayway.jsonpath.JsonPath
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.contains
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import java.time.LocalDate
import java.util.UUID

/** The categories a group uses, and how a blank one is saved. */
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

    /** Repositories can't see soft-deleted expenses, and other tests' cleanup would fail on them. */
    @AfterEach
    fun removeDeletedExpenses() {
        jdbcTemplate.update("DELETE FROM expenses WHERE deleted_at IS NOT NULL")
    }

    @Test
    fun `each category is listed once, in its most used spelling and in alphabetical order`() {
        listOf("transport", "Food", "Food", "food", "Bills", null).forEach { addExpense(it) }

        categories().andExpect {
            status { isOk() }
            jsonPath("$", contains("Bills", "Food", "transport"))
        }
    }

    @Test
    fun `when two spellings are used equally, the latest one is listed`() {
        addExpense("Food")
        addExpense("food")
        categories().andExpect { jsonPath("$", contains("food")) }

        addExpense("food")
        addExpense("Food")
        categories().andExpect { jsonPath("$", contains("Food")) }
    }

    @Test
    fun `deleted expenses and other groups don't count`() {
        addExpense("Bills")
        val deleted = addExpense("Food")
        mockMvc
            .delete("/api/v1/groups/${group.id}/expenses/$deleted") { header("Authorization", ama.bearer) }
            .andExpect { status { isNoContent() } }
        addExpense("Travel", createGroup(ama))

        categories().andExpect { jsonPath("$", contains("Bills")) }
    }

    @Test
    fun `a group without categories gives an empty list`() {
        addExpense(null)

        categories().andExpect {
            status { isOk() }
            jsonPath("$.length()") { value(0) }
        }
    }

    @Test
    fun `an archived group's categories can be read`() {
        addExpense("Food")
        group.status = GroupStatus.ARCHIVED
        groupRepository.save(group)

        categories().andExpect {
            status { isOk() }
            jsonPath("$", contains("Food"))
        }
    }

    @Test
    fun `someone who isn't a member gets the same answer as on the expense list`() {
        val outsider = createUser("Outsider")

        val answers =
            listOf("expenses", "expenses/categories").map { path ->
                mockMvc
                    .get("/api/v1/groups/${group.id}/$path") { header("Authorization", outsider.bearer) }
                    .andExpect { status { isForbidden() } }
                    .andReturn()
                    .response.contentAsString
            }

        assertThat(answers.distinct()).hasSize(1)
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

    private fun categories(): ResultActionsDsl =
        mockMvc.get("/api/v1/groups/${group.id}/expenses/categories") { header("Authorization", ama.bearer) }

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
