package com.devspace.fairshareapi.notifications

import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import com.jayway.jsonpath.JsonPath
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

/**
 * One group's life through the API, checking who each change tells and how: in the app,
 * by email, or both. Whoever makes a change is never told about it.
 */
class NotificationTriggersIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    // Ama is the admin; Kofi, Yaw, Esi and Ato are members
    private lateinit var ama: TestUser
    private lateinit var kofi: TestUser
    private lateinit var yaw: TestUser
    private lateinit var esi: TestUser
    private lateinit var ato: TestUser
    private lateinit var group: Group

    private val today = LocalDate.now(ZoneOffset.UTC)

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        kofi = createUser("Kofi")
        yaw = createUser("Yaw")
        esi = createUser("Esi")
        ato = createUser("Ato")
        group = createGroup(ama, kofi, yaw, esi, ato)
    }

    @Test
    fun `each change tells the right people, through the right channels`() {
        // Kofi pays 900 for dinner shared by Kofi, Ama and Yaw: those involved hear, Esi doesn't
        val created =
            call(
                kofi,
                "expenses",
                """
                {"title": "Dinner", "amount": 900, "expenseDate": "$today", "payers": [{"userId":"${kofi.id}"}],
                 "splitType": "EQUAL", "splits": [{"userId":"${kofi.id}"}, {"userId":"${ama.id}"}, {"userId":"${yaw.id}"}]}
                """.trimIndent(),
            ).andExpect { status { isCreated() } }
                .andReturn()
                .response.contentAsString
        val expense = JsonPath.read<String>(created, "$.id")
        assertTold("EXPENSE_ADDED", inApp = setOf(ama, yaw), email = emptySet())

        // Changing, deleting and restoring it are no more worth an email
        mockMvc
            .put("/api/v1/groups/${group.id}/expenses/$expense") {
                header("Authorization", kofi.bearer)
                contentType = MediaType.APPLICATION_JSON
                content =
                    """
                    {"title": "Supper", "amount": 900, "expenseDate": "$today", "payers": [{"userId":"${kofi.id}"}],
                     "splitType": "EQUAL", "splits": [{"userId":"${kofi.id}"}, {"userId":"${ama.id}"}, {"userId":"${yaw.id}"}],
                     "version": ${JsonPath.read<Int>(created, "$.version")}}
                    """.trimIndent()
            }.andExpect { status { isOk() } }
        assertTold("EXPENSE_EDITED", inApp = setOf(ama, yaw), email = emptySet())
        mockMvc
            .delete("/api/v1/groups/${group.id}/expenses/$expense") { header("Authorization", kofi.bearer) }
            .andExpect { status { isNoContent() } }
        assertTold("EXPENSE_DELETED", inApp = setOf(ama, yaw), email = emptySet())
        call(kofi, "expenses/$expense/restore").andExpect { status { isOk() } }
        assertTold("EXPENSE_RESTORED", inApp = setOf(ama, yaw), email = emptySet())

        // Yaw pays Kofi back: only the other party hears, each time
        val settlement =
            JsonPath.read<String>(
                call(yaw, "settlements", """{"recipientId": "${kofi.id}", "amount": 300, "proofReference": "MOMO-123"}""")
                    .andExpect { status { isCreated() } }
                    .andReturn()
                    .response.contentAsString,
                "$.id",
            )
        assertTold("SETTLEMENT_INITIATED", inApp = setOf(kofi), email = setOf(kofi))
        call(kofi, "settlements/$settlement/confirm").andExpect { status { isOk() } }
        assertTold("SETTLEMENT_CONFIRMED", inApp = setOf(yaw), email = setOf(yaw))

        // Esi leaves: everyone still there hears
        call(esi, "leave").andExpect { status { is2xxSuccessful() } }
        assertTold("MEMBER_LEFT", inApp = setOf(ama, kofi, yaw, ato), email = setOf(ama, kofi, yaw, ato))

        // Ato is removed: told by email only, as they can no longer open the group
        mockMvc
            .delete("/api/v1/groups/${group.id}/members/${ato.id}") { header("Authorization", ama.bearer) }
            .andExpect { status { isNoContent() } }
        assertTold("MEMBER_REMOVED", inApp = emptySet(), email = setOf(ato))

        // Ama archives: the active members hear, not those who left or were removed
        call(ama, "archive").andExpect { status { is2xxSuccessful() } }
        assertTold("GROUP_ARCHIVED", inApp = setOf(kofi, yaw), email = setOf(kofi, yaw))
    }

    private fun assertTold(
        type: String,
        inApp: Set<TestUser>,
        email: Set<TestUser>,
    ) {
        val notified =
            jdbcTemplate.queryForList(
                "SELECT user_id FROM notifications WHERE group_id = ? AND type = ?",
                UUID::class.java,
                group.id,
                type,
            )
        val emailed =
            jdbcTemplate.queryForList(
                "SELECT user_id FROM email_outbox WHERE group_id = ? AND notification_type = ?",
                UUID::class.java,
                group.id,
                type,
            )
        assertThat(notified).describedAs("$type in the app").containsExactlyInAnyOrderElementsOf(inApp.map { it.id })
        assertThat(emailed).describedAs("$type by email").containsExactlyInAnyOrderElementsOf(email.map { it.id })
    }

    private fun call(
        caller: TestUser,
        path: String,
        json: String? = null,
    ): ResultActionsDsl =
        mockMvc.post("/api/v1/groups/${group.id}/$path") {
            header("Authorization", caller.bearer)
            json?.let {
                contentType = MediaType.APPLICATION_JSON
                content = it
            }
        }
}
