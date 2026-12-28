package com.devspace.fairshareapi.groups.service

import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.groups.domain.MemberRole
import com.devspace.fairshareapi.groups.domain.MemberStatus
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import org.hamcrest.Matchers.containsString
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.patch
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import java.sql.Connection
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.sql.DataSource

/**
 * Changes to one group must happen one at a time. Each test holds the group's lock on its own
 * connection, standing in for another request halfway through, then checks that the request under
 * test waits and afterwards answers from the state the other "request" left behind.
 */
class GroupLockIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var dataSource: DataSource

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    private val executor = Executors.newSingleThreadExecutor()

    // Ama is the admin; Kofi and Yaw are members
    private lateinit var ama: TestUser
    private lateinit var kofi: TestUser
    private lateinit var yaw: TestUser
    private lateinit var group: Group

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        kofi = createUser("Kofi")
        yaw = createUser("Yaw")
        group = createGroup(ama, kofi, yaw)
    }

    /** Repositories can't see soft-deleted expenses, and other tests' cleanup would fail on them. */
    @AfterEach
    fun tearDown() {
        executor.shutdownNow()
        jdbcTemplate.update("DELETE FROM expenses WHERE deleted_at IS NOT NULL")
    }

    @Test
    fun `adding an expense waits, then sees that a participant left`() {
        whileGroupLocked(
            change = { setStatus(it, kofi, MemberStatus.LEFT) },
            request = { addExpense(ama, payer = ama, ama, kofi) },
        ).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("BUSINESS_RULE_VIOLATION") }
        }
    }

    @Test
    fun `adding an expense waits, then sees that the group was archived`() {
        whileGroupLocked(
            change = { it.execute("UPDATE groups SET status = 'ARCHIVED' WHERE id = ?", group.id) },
            request = { addExpense(ama, payer = ama, ama, kofi) },
        ).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("ARCHIVED_GROUP") }
        }
    }

    @Test
    fun `deleting an expense waits, then sees that a participant left`() {
        val expenseId =
            dataSource.connection.use { c ->
                c.autoCommit = false
                insertExpense(c, payer = ama, ama, kofi).also { c.commit() }
            }

        whileGroupLocked(
            change = { setStatus(it, kofi, MemberStatus.LEFT) },
            request = { mockMvc.delete("/api/v1/groups/${group.id}/expenses/$expenseId") { header("Authorization", ama.bearer) } },
        ).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.message", containsString("Kofi"))
        }
    }

    @Test
    fun `editing an expense waits, then sees that a participant it adds has left`() {
        val expenseId =
            dataSource.connection.use { c ->
                c.autoCommit = false
                insertExpense(c, payer = ama, ama, kofi).also { c.commit() }
            }

        whileGroupLocked(
            change = { setStatus(it, yaw, MemberStatus.LEFT) },
            request = {
                mockMvc.put("/api/v1/groups/${group.id}/expenses/$expenseId") {
                    header("Authorization", ama.bearer)
                    contentType = MediaType.APPLICATION_JSON
                    content =
                        """
                        {
                          "title": "Dinner",
                          "amount": 1500,
                          "payers": [{"userId": "${ama.id}"}],
                          "expenseDate": "${LocalDate.now()}",
                          "splitType": "EQUAL",
                          "splits": [{"userId":"${ama.id}"},{"userId":"${kofi.id}"},{"userId":"${yaw.id}"}]
                        }
                        """.trimIndent()
                }
            },
        ).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.message", containsString("not an active member"))
        }
    }

    @Test
    fun `leaving waits, then sees an expense added in the meantime`() {
        whileGroupLocked(
            change = { insertExpense(it, payer = ama, ama, kofi) },
            request = { mockMvc.post("/api/v1/groups/${group.id}/leave") { header("Authorization", kofi.bearer) } },
        ).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("UNSETTLED_BALANCE") }
        }
    }

    @Test
    fun `removing a member waits, then sees an expense added in the meantime`() {
        whileGroupLocked(
            change = { insertExpense(it, payer = ama, ama, kofi) },
            request = {
                mockMvc.delete("/api/v1/groups/${group.id}/members/${kofi.id}") { header("Authorization", ama.bearer) }
            },
        ).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("UNSETTLED_BALANCE") }
        }
    }

    @Test
    fun `an admin leaving waits, then sees that the other admin left first`() {
        setRole(kofi, MemberRole.ADMIN)

        whileGroupLocked(
            change = { setStatus(it, ama, MemberStatus.LEFT) },
            request = { mockMvc.post("/api/v1/groups/${group.id}/leave") { header("Authorization", kofi.bearer) } },
        ).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.message", containsString("last Admin"))
        }
    }

    @Test
    fun `a role change waits, then sees that the caller was demoted first`() {
        setRole(kofi, MemberRole.ADMIN)

        whileGroupLocked(
            change = {
                it.execute("UPDATE group_members SET role = 'MEMBER' WHERE group_id = ? AND user_id = ?", group.id, ama.id)
            },
            request = {
                mockMvc.patch("/api/v1/groups/${group.id}/members/${kofi.id}/role") {
                    header("Authorization", ama.bearer)
                    contentType = MediaType.APPLICATION_JSON
                    content = """{"role":"MEMBER"}"""
                }
            },
        ).andExpect { status { isForbidden() } }
    }

    @Test
    fun `archiving waits for a change in progress`() {
        whileGroupLocked(
            change = { it.execute("UPDATE groups SET status = 'ARCHIVED' WHERE id = ?", group.id) },
            request = { mockMvc.post("/api/v1/groups/${group.id}/archive") { header("Authorization", ama.bearer) } },
        ).andExpect { status { isBadRequest() } }
    }

    @Test
    fun `an outsider is refused at once without waiting for the lock`() {
        val outsider = createUser("Outsider")
        val connection = lockGroup()
        try {
            val result =
                executor.submit<ResultActionsDsl> { addExpense(outsider, payer = ama, ama) }.get(2, TimeUnit.SECONDS)
            result.andExpect { status { isForbidden() } }
        } finally {
            connection.rollback()
            connection.close()
        }
    }

    /**
     * Holds the group's lock, starts [request] on another thread, checks that it waits, then makes
     * [change] in the locking transaction and commits. Returns the request's response.
     */
    private fun whileGroupLocked(
        change: (Connection) -> Unit,
        request: () -> ResultActionsDsl,
    ): ResultActionsDsl {
        val connection = lockGroup()
        try {
            val response = executor.submit<ResultActionsDsl> { request() }
            Thread.sleep(500)
            assertFalse(response.isDone, "The request should wait for the group's lock")

            change(connection)
            connection.commit()

            return response.get(10, TimeUnit.SECONDS)
        } finally {
            if (!connection.isClosed) {
                connection.rollback()
                connection.close()
            }
        }
    }

    private fun lockGroup(): Connection {
        val connection = dataSource.connection
        connection.autoCommit = false
        connection.prepareStatement("SELECT id FROM groups WHERE id = ? FOR NO KEY UPDATE").use {
            it.setObject(1, group.id)
            assertTrue(it.executeQuery().next())
        }
        return connection
    }

    private fun addExpense(
        caller: TestUser,
        payer: TestUser,
        vararg participants: TestUser,
    ): ResultActionsDsl =
        mockMvc.post("/api/v1/groups/${group.id}/expenses") {
            header("Authorization", caller.bearer)
            contentType = MediaType.APPLICATION_JSON
            content =
                """
                {
                  "title": "Dinner",
                  "amount": ${participants.size * 500},
                  "payers": [{"userId": "${payer.id}"}],
                  "expenseDate": "${LocalDate.now()}",
                  "splitType": "EQUAL",
                  "splits": [${participants.joinToString(",") { """{"userId":"${it.id}"}""" }}]
                }
                """.trimIndent()
        }

    /** Inserts an expense of 500 per participant, split equally, on [connection]. */
    private fun insertExpense(
        connection: Connection,
        payer: TestUser,
        vararg participants: TestUser,
    ): UUID {
        val expenseId = UUID.randomUUID()
        connection.execute(
            """
            INSERT INTO expenses (id, group_id, title, amount, split_type, created_by,
                                  original_currency, original_amount, exchange_rate, rate_date)
            VALUES (?, ?, 'Dinner', ?, 'EQUAL', ?, 'USD', ?, 1, CURRENT_DATE)
            """.trimIndent(),
            expenseId,
            group.id,
            participants.size * 500L,
            payer.id,
            participants.size * 500L,
        )
        connection.execute(
            "INSERT INTO expense_payers (id, expense_id, user_id, amount, original_amount) VALUES (?, ?, ?, ?, ?)",
            UUID.randomUUID(),
            expenseId,
            payer.id,
            participants.size * 500L,
            participants.size * 500L,
        )
        participants.forEach {
            connection.execute(
                """
                INSERT INTO expense_splits (id, expense_id, user_id, amount, target_currency, exchange_rate, original_amount)
                VALUES (?, ?, ?, 500, 'USD', 1, 500)
                """.trimIndent(),
                UUID.randomUUID(),
                expenseId,
                it.id,
            )
        }
        return expenseId
    }

    private fun setStatus(
        connection: Connection,
        member: TestUser,
        status: MemberStatus,
    ) {
        // joined_at comes from the JVM's clock and now() from the database's, which can be behind it:
        // GREATEST keeps left_at from landing before the join (the chk_member_dates constraint)
        connection.execute(
            "UPDATE group_members SET status = ?, left_at = GREATEST(now(), joined_at) WHERE group_id = ? AND user_id = ?",
            status.name,
            group.id,
            member.id,
        )
    }

    private fun setRole(
        member: TestUser,
        role: MemberRole,
    ) {
        val membership = groupMemberRepository.findByGroupIdAndUserIdAndStatus(group.id, member.id, MemberStatus.ACTIVE)!!
        membership.role = role
        groupMemberRepository.save(membership)
    }

    private fun Connection.execute(
        sql: String,
        vararg params: Any,
    ) {
        prepareStatement(sql).use { statement ->
            params.forEachIndexed { i, value -> statement.setObject(i + 1, value) }
            assertEquals(false, statement.execute())
        }
    }
}
