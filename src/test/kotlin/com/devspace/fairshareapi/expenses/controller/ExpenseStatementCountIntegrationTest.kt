package com.devspace.fairshareapi.expenses.controller

import com.devspace.fairshareapi.shared.countQueries
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import jakarta.persistence.EntityManagerFactory
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.post
import java.time.LocalDate
import java.util.UUID

/** Shares and notifications are saved in batches, so more people on an expense cost no more statements. */
class ExpenseStatementCountIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var entityManagerFactory: EntityManagerFactory

    @Test
    fun `adding an expense takes as many statements for 30 people as for 6`() {
        val six = statementsToAdd(people = 6)
        val thirty = statementsToAdd(people = 30)
        println("Statements to add an expense: 6 people $six, 30 people $thirty")

        assertThat(thirty).isEqualTo(six)
        assertThat(thirty).isLessThanOrEqualTo(16)
    }

    private fun statementsToAdd(people: Int): Long {
        val members = (1..people).map { createUser("Member$it") }
        val ama = members.first()
        val group = createGroup(ama, *members.drop(1).toTypedArray())
        val splits = members.joinToString { """{"userId": "${it.id}"}""" }

        return entityManagerFactory.countQueries {
            mockMvc
                .post("/api/v1/groups/${group.id}/expenses") {
                    header("Authorization", ama.bearer)
                    header("Idempotency-Key", UUID.randomUUID().toString())
                    contentType = MediaType.APPLICATION_JSON
                    content =
                        """
                        {"title": "Dinner", "amount": 9000, "payers": [{"userId": "${ama.id}"}],
                         "expenseDate": "${LocalDate.now()}", "splitType": "EQUAL", "splits": [$splits]}
                        """.trimIndent()
                }.andExpect { status { isCreated() } }
        }
    }
}
