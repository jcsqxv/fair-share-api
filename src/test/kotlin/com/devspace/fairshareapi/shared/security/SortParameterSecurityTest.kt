package com.devspace.fairshareapi.shared.security

import com.devspace.fairshareapi.groups.domain.Group
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import java.time.LocalDate

/**
 * The expenses list is a native query, so a sort value becomes part of its
 * ORDER BY clause. Only known fields may be used; anything else is a 400,
 * on every list.
 */
class SortParameterSecurityTest : ApiSecurityTestBase() {
    private lateinit var admin: TestUser
    private lateinit var group: Group

    @BeforeEach
    fun setUp() {
        admin = createUser("admin")
        group = createGroup(admin)
    }

    private fun listExpenses(sort: String) =
        mockMvc.get("/api/v1/groups/${group.id}/expenses") {
            header("Authorization", admin.bearer)
            param("sort", sort)
        }

    private fun addExpense(
        title: String,
        amount: Long,
    ) {
        mockMvc
            .post("/api/v1/groups/${group.id}/expenses") {
                header("Authorization", admin.bearer)
                contentType = MediaType.APPLICATION_JSON
                content =
                    """{"title": "$title", "amount": $amount, "payers": [{"userId": "${admin.id}"}],
                       "expenseDate": "${LocalDate.now()}", "splitType": "EQUAL",
                       "splits": [{"userId": "${admin.id}"}]}"""
            }.andExpect { status { isCreated() } }
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "unknownField",
            "EXPENSEDATE",
            "expense_date",
            "1",
            "id;drop table expenses",
            "(select 1)",
            "amount desc",
            // A storage key means nothing to sort by
            "receiptUrl",
        ],
    )
    fun `unknown or malformed sort is rejected with 400`(sort: String) {
        listExpenses(sort).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("INVALID_SORT") }
        }
    }

    // Sort values arrive decoded; Spring Data decodes them again, so a '%' left over broke that step
    @ParameterizedTest
    @ValueSource(strings = ["%", "ZAP%n%s%n%s", "type %SYSTEMROOT%\\win.ini", "%61mount", "amount%2Cdesc"])
    fun `a sort value with a percent sign is a 400 on every paged list`(sort: String) {
        listOf(
            "/api/v1/groups/${group.id}/expenses",
            "/api/v1/groups/${group.id}/recurring-expenses",
            "/api/v1/groups/${group.id}/settlements",
            "/api/v1/groups/${group.id}/audit-logs",
            "/api/v1/groups",
            "/api/v1/notifications",
        ).forEach { path ->
            mockMvc
                .get(path) {
                    header("Authorization", admin.bearer)
                    param("sort", sort)
                }.andExpect {
                    status { isBadRequest() }
                    jsonPath("$.error.code") { value("INVALID_SORT") }
                    jsonPath("$.error.message") { value("Sort values can't contain '%'.") }
                }
        }
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "expenseDate,desc", "createdAt,asc", "updatedAt", "amount", "title",
            "category", "notes", "splitType", "deletedAt", "id", "createdBy",
        ],
    )
    fun `known sort fields are accepted`(sort: String) {
        listExpenses(sort).andExpect { status { isOk() } }
    }

    @Test
    fun `valid sort still orders the results`() {
        addExpense("Middle", 2000)
        addExpense("Cheap", 1000)
        addExpense("Dear", 3000)

        listExpenses("amount,desc").andExpect {
            status { isOk() }
            jsonPath("$.content[0].title") { value("Dear") }
            jsonPath("$.content[1].title") { value("Middle") }
            jsonPath("$.content[2].title") { value("Cheap") }
        }
    }
}
