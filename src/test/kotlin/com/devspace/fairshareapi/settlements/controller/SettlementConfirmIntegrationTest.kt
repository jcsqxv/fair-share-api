package com.devspace.fairshareapi.settlements.controller

import com.devspace.fairshareapi.expenses.balances.service.BalanceService
import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.notifications.shown
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import com.jayway.jsonpath.JsonPath
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.post
import org.springframework.transaction.support.TransactionTemplate
import java.sql.Connection
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.sql.DataSource

/** The recipient confirms a pending settlement, which then counts in every balance. */
class SettlementConfirmIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    @Autowired
    private lateinit var balanceService: BalanceService

    @Autowired
    private lateinit var dataSource: DataSource

    private val executor = Executors.newSingleThreadExecutor()

    // A USD group: Ama is the admin; Kofi and Yaw are members
    private lateinit var ama: TestUser
    private lateinit var kofi: TestUser
    private lateinit var yaw: TestUser
    private lateinit var outsider: TestUser
    private lateinit var group: Group

    private val today = LocalDate.now(ZoneOffset.UTC)

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        kofi = createUser("Kofi")
        yaw = createUser("Yaw")
        outsider = createUser("Outsider")
        group = createGroup(ama, kofi, yaw)
    }

    /** Other suites' cleanup knows nothing of settlements, so this test removes its own rows. */
    @AfterEach
    fun tearDown() {
        transactionTemplate.executeWithoutResult {
            jdbcTemplate.update("DELETE FROM settlements WHERE payer_id = ?", kofi.id)
            jdbcTemplate.update("DELETE FROM expenses WHERE group_id = ?", group.id)
        }
    }

    @Test
    fun `the recipient confirms a settlement, and it counts in the balances`() {
        val id = kofiPaysAma()
        assertThat(balanceService.deriveBalances(group.id)[kofi.id]).isEqualTo(-300L)

        confirm(ama, id).andExpect {
            status { isOk() }
            jsonPath("$.id") { value(id.toString()) }
            jsonPath("$.status") { value("CONFIRMED") }
            jsonPath("$.payer.id") { value(kofi.id.toString()) }
            jsonPath("$.recipient.id") { value(ama.id.toString()) }
            jsonPath("$.amount") { value(300) }
            jsonPath("$.proofReference") { value("MOMO-123") }
            jsonPath("$.resolvedAt") { exists() }
        }

        val row = jdbcTemplate.queryForMap("SELECT status, resolved_at FROM settlements WHERE id = ?", id)
        assertThat(row["status"]).isEqualTo("CONFIRMED")
        assertThat(row["resolved_at"]).isNotNull()
        val balances = balanceService.deriveBalances(group.id)
        assertThat(balances[kofi.id] ?: 0L).isZero()
        assertThat(balances[ama.id] ?: 0L).isZero()
    }

    @Test
    fun `only the recipient can confirm`() {
        val id = kofiPaysAma()

        confirm(kofi, id).andExpect { status { isForbidden() } }
        confirm(yaw, id).andExpect { status { isForbidden() } }
        confirm(outsider, id).andExpect { status { isForbidden() } }

        assertThat(statusOf(id)).isEqualTo("PENDING")
    }

    @Test
    fun `a recipient who has left the group can't confirm`() {
        val id = kofiPaysAma()
        jdbcTemplate.update(
            "UPDATE group_members SET status = 'LEFT', left_at = joined_at WHERE group_id = ? AND user_id = ?",
            group.id,
            ama.id,
        )

        confirm(ama, id).andExpect { status { isForbidden() } }
        assertThat(statusOf(id)).isEqualTo("PENDING")
    }

    @Test
    fun `only an open settlement can be confirmed`() {
        val id = kofiPaysAma()
        confirm(ama, id).andExpect { status { isOk() } }

        confirm(ama, id).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("INVALID_STATE_TRANSITION") }
        }

        listOf("DISPUTED", "CANCELLED").forEach { status ->
            jdbcTemplate.update(
                """
                UPDATE settlements SET status = ?, dispute_reason = CASE WHEN ? = 'DISPUTED' THEN 'test' END,
                                       closed_at = CASE WHEN ? = 'DISPUTED' THEN now() END WHERE id = ?
                """.trimIndent(),
                status,
                status,
                status,
                id,
            )
            confirm(ama, id).andExpect {
                status { isBadRequest() }
                jsonPath("$.error.code") { value("INVALID_STATE_TRANSITION") }
            }
            assertThat(statusOf(id)).isEqualTo(status)
        }
    }

    @Test
    fun `a settlement from another group or one that does not exist is not found`() {
        val other = createGroup(ama, kofi)
        val elsewhere = UUID.randomUUID()
        jdbcTemplate.update(
            """
            INSERT INTO settlements (id, group_id, payer_id, recipient_id, amount, status, proof_type, proof_reference, settled_at, created_at)
            VALUES (?, ?, ?, ?, 100, 'PENDING', 'TRANSACTION_REFERENCE', 'test', current_date, now())
            """.trimIndent(),
            elsewhere,
            other.id,
            kofi.id,
            ama.id,
        )

        confirm(ama, elsewhere).andExpect {
            status { isNotFound() }
            jsonPath("$.error.code") { value("SETTLEMENT_NOT_FOUND") }
        }
        confirm(ama, UUID.randomUUID()).andExpect {
            status { isNotFound() }
            jsonPath("$.error.code") { value("SETTLEMENT_NOT_FOUND") }
        }
        assertThat(statusOf(elsewhere)).isEqualTo("PENDING")
    }

    @Test
    fun `nothing can be confirmed in an archived group`() {
        val id = kofiPaysAma()
        jdbcTemplate.update("UPDATE groups SET status = 'ARCHIVED' WHERE id = ?", group.id)

        confirm(ama, id).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("ARCHIVED_GROUP") }
        }
        assertThat(statusOf(id)).isEqualTo("PENDING")
    }

    @Test
    fun `the payer is told, and the confirmation is audited`() {
        val id = kofiPaysAma()

        confirm(ama, id).andExpect { status { isOk() } }

        assertThat(
            jdbcTemplate.queryForList(
                "SELECT user_id, group_id, ${shown(
                    "title",
                )} AS title, ${shown("body")} AS body FROM notifications WHERE resource_id = ? AND type = 'SETTLEMENT_CONFIRMED'",
                id,
            ),
        ).containsExactly(
            mapOf(
                "user_id" to kofi.id,
                "group_id" to group.id,
                "title" to "Ama confirmed your payment of USD 3.00",
                "body" to null,
            ),
        )
        val audit =
            jdbcTemplate.queryForMap(
                """
                SELECT actor_id, resource_type, "before"::text AS before, "after"::text AS after
                FROM audit_logs WHERE action = 'SETTLEMENT_CONFIRMED' AND resource_id = ?
                """.trimIndent(),
                id,
            )
        assertThat(audit["actor_id"]).isEqualTo(ama.id)
        assertThat(audit["resource_type"]).isEqualTo("SETTLEMENT")
        assertThat(audit["before"] as String).contains("PENDING")
        assertThat(audit["after"] as String).contains("CONFIRMED", "resolvedAt")
    }

    @Test
    fun `a confirmation waits for the group's lock and then sees the settlement's new state`() {
        val id = kofiPaysAma()
        val connection = lockGroup()
        try {
            val response = executor.submit<ResultActionsDsl> { confirm(ama, id) }
            Thread.sleep(500)
            assertFalse(response.isDone, "The confirmation should wait for the group's lock")

            // The payer cancels while the lock is held
            connection.prepareStatement("UPDATE settlements SET status = 'CANCELLED', resolved_at = now() WHERE id = ?").use {
                it.setObject(1, id)
                it.executeUpdate()
            }
            connection.commit()

            response.get(10, TimeUnit.SECONDS).andExpect {
                status { isBadRequest() }
                jsonPath("$.error.code") { value("INVALID_STATE_TRANSITION") }
            }
        } finally {
            if (!connection.isClosed) {
                connection.rollback()
                connection.close()
            }
        }
        assertThat(statusOf(id)).isEqualTo("CANCELLED")
    }

    /** Kofi owes Ama 300 for dinner and starts a settlement of all of it. */
    private fun kofiPaysAma(): UUID {
        mockMvc
            .post("/api/v1/groups/${group.id}/expenses") {
                header("Authorization", ama.bearer)
                contentType = MediaType.APPLICATION_JSON
                content =
                    """
                    {"title": "Dinner", "amount": 600, "expenseDate": "$today",
                     "payers": [{"userId":"${ama.id}"}], "splitType": "EXACT",
                     "splits": [{"userId":"${ama.id}","amount":300}, {"userId":"${kofi.id}","amount":300}]}
                    """.trimIndent()
            }.andExpect { status { isCreated() } }
        val response =
            mockMvc
                .post("/api/v1/groups/${group.id}/settlements") {
                    header("Authorization", kofi.bearer)
                    contentType = MediaType.APPLICATION_JSON
                    content = """{"recipientId": "${ama.id}", "amount": 300, "proofReference": "MOMO-123"}"""
                }.andExpect { status { isCreated() } }
                .andReturn()
                .response.contentAsString
        return UUID.fromString(JsonPath.read(response, "$.id"))
    }

    private fun confirm(
        caller: TestUser,
        settlementId: UUID,
    ): ResultActionsDsl =
        mockMvc.post("/api/v1/groups/${group.id}/settlements/$settlementId/confirm") {
            header("Authorization", caller.bearer)
        }

    private fun statusOf(id: UUID): String =
        jdbcTemplate.queryForObject("SELECT status FROM settlements WHERE id = ?", String::class.java, id)!!

    private fun lockGroup(): Connection {
        val connection = dataSource.connection
        connection.autoCommit = false
        connection.prepareStatement("SELECT id FROM groups WHERE id = ? FOR NO KEY UPDATE").use {
            it.setObject(1, group.id)
            assertTrue(it.executeQuery().next())
        }
        return connection
    }
}
