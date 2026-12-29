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

/** The payer cancels their own pending settlement; it never counts in a balance. */
class SettlementCancelIntegrationTest : ApiSecurityTestBase() {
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
    fun `the payer cancels a settlement, and balances ignore it`() {
        val id = kofiPaysAma()

        cancel(kofi, id).andExpect {
            status { isOk() }
            jsonPath("$.id") { value(id.toString()) }
            jsonPath("$.status") { value("CANCELLED") }
            jsonPath("$.disputeReason") { value(null) }
            jsonPath("$.resolvedAt") { exists() }
        }

        val row = jdbcTemplate.queryForMap("SELECT status, resolved_at FROM settlements WHERE id = ?", id)
        assertThat(row["status"]).isEqualTo("CANCELLED")
        assertThat(row["resolved_at"]).isNotNull()
        assertThat(balanceService.deriveBalances(group.id)[kofi.id]).isEqualTo(-300L)
    }

    @Test
    fun `only the payer can cancel`() {
        val id = kofiPaysAma()

        cancel(ama, id).andExpect { status { isForbidden() } }
        cancel(yaw, id).andExpect { status { isForbidden() } }
        cancel(outsider, id).andExpect { status { isForbidden() } }
        // A payer who has left no longer has access
        jdbcTemplate.update(
            "UPDATE group_members SET status = 'LEFT', left_at = joined_at WHERE group_id = ? AND user_id = ?",
            group.id,
            kofi.id,
        )
        cancel(kofi, id).andExpect { status { isForbidden() } }

        assertThat(statusOf(id)).isEqualTo("PENDING")
    }

    @Test
    fun `only an open settlement can be cancelled`() {
        val id = kofiPaysAma()
        cancel(kofi, id).andExpect { status { isOk() } }

        cancel(kofi, id).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("INVALID_STATE_TRANSITION") }
        }

        listOf(Triple("CONFIRMED", null, null), Triple("DISPUTED", "Never arrived", "now")).forEach { (status, reason, closedAt) ->
            jdbcTemplate.update(
                "UPDATE settlements SET status = ?, dispute_reason = ?, closed_at = ?::timestamptz WHERE id = ?",
                status,
                reason,
                closedAt,
                id,
            )
            cancel(kofi, id).andExpect {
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
            INSERT INTO settlements (id, group_id, payer_id, recipient_id, amount, status, proof_type, proof_reference)
            VALUES (?, ?, ?, ?, 100, 'PENDING', 'TRANSACTION_REFERENCE', 'test')
            """.trimIndent(),
            elsewhere,
            other.id,
            kofi.id,
            ama.id,
        )

        cancel(kofi, elsewhere).andExpect {
            status { isNotFound() }
            jsonPath("$.error.code") { value("SETTLEMENT_NOT_FOUND") }
        }
        cancel(kofi, UUID.randomUUID()).andExpect { status { isNotFound() } }
        assertThat(statusOf(elsewhere)).isEqualTo("PENDING")
    }

    @Test
    fun `nothing can be cancelled in an archived group`() {
        val id = kofiPaysAma()
        jdbcTemplate.update("UPDATE groups SET status = 'ARCHIVED' WHERE id = ?", group.id)

        cancel(kofi, id).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("ARCHIVED_GROUP") }
        }
        assertThat(statusOf(id)).isEqualTo("PENDING")
    }

    @Test
    fun `the recipient is told, and the cancellation is audited`() {
        val id = kofiPaysAma()

        cancel(kofi, id).andExpect { status { isOk() } }

        assertThat(
            jdbcTemplate.queryForList(
                "SELECT user_id, group_id, ${shown(
                    "title",
                )} AS title, ${shown("body")} AS body FROM notifications WHERE resource_id = ? AND type = 'SETTLEMENT_CANCELLED'",
                id,
            ),
        ).containsExactly(
            mapOf(
                "user_id" to ama.id,
                "group_id" to group.id,
                "title" to "Kofi cancelled their payment of USD 3.00",
                "body" to null,
            ),
        )
        val audit =
            jdbcTemplate.queryForMap(
                """
                SELECT actor_id, resource_type, "before"::text AS before, "after"::text AS after
                FROM audit_logs WHERE action = 'SETTLEMENT_CANCELLED' AND resource_id = ?
                """.trimIndent(),
                id,
            )
        assertThat(audit["actor_id"]).isEqualTo(kofi.id)
        assertThat(audit["resource_type"]).isEqualTo("SETTLEMENT")
        assertThat(audit["before"] as String).contains("PENDING")
        assertThat(audit["after"] as String).contains("CANCELLED", "resolvedAt")
    }

    @Test
    fun `a cancellation waits for the group's lock and then sees the settlement's new state`() {
        val id = kofiPaysAma()
        val connection = lockGroup()
        try {
            val response = executor.submit<ResultActionsDsl> { cancel(kofi, id) }
            Thread.sleep(500)
            assertFalse(response.isDone, "The cancellation should wait for the group's lock")

            // The recipient confirms while the lock is held
            connection.prepareStatement("UPDATE settlements SET status = 'CONFIRMED', resolved_at = now() WHERE id = ?").use {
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
        assertThat(statusOf(id)).isEqualTo("CONFIRMED")
    }

    @Test
    fun `after cancelling the payer can start a new settlement`() {
        val id = kofiPaysAma()
        cancel(kofi, id).andExpect { status { isOk() } }

        startSettlement().andExpect { status { isCreated() } }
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
            startSettlement()
                .andExpect { status { isCreated() } }
                .andReturn()
                .response.contentAsString
        return UUID.fromString(JsonPath.read(response, "$.id"))
    }

    private fun startSettlement(): ResultActionsDsl =
        mockMvc.post("/api/v1/groups/${group.id}/settlements") {
            header("Authorization", kofi.bearer)
            contentType = MediaType.APPLICATION_JSON
            content = """{"recipientId": "${ama.id}", "amount": 300, "proofReference": "MOMO-123"}"""
        }

    private fun cancel(
        caller: TestUser,
        settlementId: UUID,
    ): ResultActionsDsl =
        mockMvc.post("/api/v1/groups/${group.id}/settlements/$settlementId/cancel") {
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
