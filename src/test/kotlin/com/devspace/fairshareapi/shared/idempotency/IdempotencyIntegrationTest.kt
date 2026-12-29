package com.devspace.fairshareapi.shared.idempotency

import com.devspace.fairshareapi.expenses.dto.ExpenseRequest
import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import com.jayway.jsonpath.JsonPath
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.containsString
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.core.io.ClassPathResource
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.init.ScriptUtils
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.post
import tools.jackson.databind.ObjectMapper
import java.sql.Connection
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.sql.DataSource

/** A repeated create with the same Idempotency-Key returns the first result instead of saving again. */
class IdempotencyIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var dataSource: DataSource

    @Autowired
    private lateinit var cleanupJob: IdempotencyCleanupJob

    private val executor = Executors.newFixedThreadPool(2)

    private lateinit var ama: TestUser
    private lateinit var kofi: TestUser
    private lateinit var group: Group

    @Autowired
    private lateinit var objectMapper: ObjectMapper

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        kofi = createUser("Kofi")
        group = createGroup(ama, kofi)
    }

    @AfterEach
    fun tearDown() {
        executor.shutdownNow()
    }

    @Test
    fun `a repeat returns the first response and saves once`() {
        val key = UUID.randomUUID()

        val first = addExpense(ama, key).andExpect { status { isCreated() } }.body()
        val second =
            addExpense(ama, key)
                .andExpect {
                    status { isCreated() }
                    header { string("Idempotent-Replayed", "true") }
                }.body()

        assertThat(second).isEqualTo(first)
        assertThat(expenseCount()).isEqualTo(1)
        val id = JsonPath.read<String>(first, "$.id")
        assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE resource_id = ?::uuid AND action = 'EXPENSE_CREATED'", id))
            .isEqualTo(1)
        // One per person on the expense other than its creator (here Kofi), not one per request
        assertThat(count("SELECT COUNT(*) FROM notifications WHERE resource_id = ?::uuid", id)).isEqualTo(1)
    }

    @Test
    fun `a repeat names the creator as they are now, with a fresh avatar link`() {
        val key = UUID.randomUUID()
        val id = JsonPath.read<String>(addExpense(ama, key).body(), "$.id")
        val avatarKey = "avatars/${ama.id}/new.png"
        jdbcTemplate.update("UPDATE users SET avatar_key = ? WHERE id = ?", avatarKey, ama.id)

        addExpense(ama, key).andExpect {
            status { isCreated() }
            header { string("Idempotent-Replayed", "true") }
            jsonPath("$.id") { value(id) }
            jsonPath("$.createdBy.avatarUrl", containsString(avatarKey))
            jsonPath("$.createdBy.avatarUrl", containsString("X-Amz-Signature"))
        }
    }

    @Test
    fun `a response stored with only the creator's id can still be repeated once migrated`() {
        val key = UUID.randomUUID()
        val id = JsonPath.read<String>(addExpense(ama, key).body(), "$.id")
        jdbcTemplate.update(
            "UPDATE idempotency_keys SET response = jsonb_set(response, '{createdBy}', to_jsonb(?::text)) WHERE idempotency_key = ?",
            ama.id.toString(),
            key,
        )

        dataSource.connection.use {
            ScriptUtils.executeSqlScript(it, ClassPathResource("db/migration/V33__expense_replay_creator.sql"))
        }

        addExpense(ama, key).andExpect {
            status { isCreated() }
            header { string("Idempotent-Replayed", "true") }
            jsonPath("$.id") { value(id) }
            jsonPath("$.createdBy.id") { value(ama.id.toString()) }
            jsonPath("$.createdBy.displayName") { value("Ama") }
        }
        assertThat(expenseCount()).isEqualTo(1)
    }

    @Test
    fun `an expense added before versions existed can still be repeated`() {
        val key = UUID.randomUUID()
        val id = JsonPath.read<String>(addExpense(ama, key).body(), "$.id")
        jdbcTemplate.update("UPDATE idempotency_keys SET response = response - 'version' WHERE idempotency_key = ?", key)
        // The fingerprint is made from this JSON, so it must look as it did then
        assertThat(objectMapper.writeValueAsString(objectMapper.readValue(body(), ExpenseRequest::class.java))).doesNotContain("version")

        addExpense(ama, key).andExpect {
            status { isCreated() }
            header { string("Idempotent-Replayed", "true") }
            jsonPath("$.id") { value(id) }
            jsonPath("$.version") { value(1) }
        }
    }

    @Test
    fun `the first response carries no replay header`() {
        addExpense(ama, UUID.randomUUID()).andExpect {
            status { isCreated() }
            header { doesNotExist("Idempotent-Replayed") }
        }
    }

    @Test
    fun `the same key with a different body is refused and saves nothing`() {
        val key = UUID.randomUUID()
        addExpense(ama, key, title = "Dinner")

        addExpense(ama, key, title = "Lunch").andExpect {
            status { isUnprocessableContent() }
            jsonPath("$.error.code") { value("IDEMPOTENCY_KEY_REUSED") }
        }
        assertThat(expenseCount()).isEqualTo(1)
    }

    @Test
    fun `the same key for another group is refused`() {
        val key = UUID.randomUUID()
        addExpense(ama, key)
        val otherGroup = createGroup(ama, kofi)

        addExpense(ama, key, groupId = otherGroup.id).andExpect {
            status { isUnprocessableContent() }
            jsonPath("$.error.code") { value("IDEMPOTENCY_KEY_REUSED") }
        }
        assertThat(count("SELECT COUNT(*) FROM expenses WHERE group_id = ?", otherGroup.id)).isZero()
    }

    @Test
    fun `keys belong to one user, so another user's same key saves separately`() {
        val key = UUID.randomUUID()

        val first = addExpense(ama, key).body()
        val second = addExpense(kofi, key).andExpect { header { doesNotExist("Idempotent-Replayed") } }.body()

        assertThat(JsonPath.read<String>(second, "$.id")).isNotEqualTo(JsonPath.read<String>(first, "$.id"))
        assertThat(expenseCount()).isEqualTo(2)
    }

    @Test
    fun `without a key every request saves`() {
        addExpense(ama, key = null).andExpect { status { isCreated() } }
        addExpense(ama, key = null).andExpect { status { isCreated() } }
        assertThat(expenseCount()).isEqualTo(2)
    }

    @Test
    fun `a key that is not a UUID is refused`() {
        mockMvc
            .post("/api/v1/groups/${group.id}/expenses") {
                header("Authorization", ama.bearer)
                header("Idempotency-Key", "not-a-uuid")
                contentType = MediaType.APPLICATION_JSON
                content = body()
            }.andExpect {
                status { isBadRequest() }
                jsonPath("$.error.code") { value("BAD_REQUEST") }
            }
        assertThat(expenseCount()).isZero()
    }

    @Test
    fun `a failed first try keeps no key, so the same request can be retried`() {
        val key = UUID.randomUUID()
        jdbcTemplate.update("UPDATE groups SET status = 'ARCHIVED' WHERE id = ?", group.id)
        addExpense(ama, key).andExpect { status { isBadRequest() } }
        assertThat(count("SELECT COUNT(*) FROM idempotency_keys WHERE idempotency_key = ?", key)).isZero()

        jdbcTemplate.update("UPDATE groups SET status = 'ACTIVE' WHERE id = ?", group.id)
        addExpense(ama, key).andExpect {
            status { isCreated() }
            header { doesNotExist("Idempotent-Replayed") }
        }
        assertThat(expenseCount()).isEqualTo(1)
    }

    @Test
    fun `a failed first try can be retried with a corrected body`() {
        val key = UUID.randomUUID()
        addExpense(ama, key, amount = 0).andExpect { status { isBadRequest() } }

        addExpense(ama, key, amount = 900).andExpect { status { isCreated() } }
        assertThat(expenseCount()).isEqualTo(1)
    }

    @Test
    fun `two requests with one key at the same moment save once`() {
        val key = UUID.randomUUID()
        val connection = lockGroup()
        try {
            // The first claims the key, then waits for the group's lock; the second waits for the first's key
            val first = executor.submit<ResultActionsDsl> { addExpense(ama, key) }
            Thread.sleep(500)
            val second = executor.submit<ResultActionsDsl> { addExpense(ama, key) }
            Thread.sleep(500)
            assertFalse(first.isDone || second.isDone, "Both requests should be waiting")

            connection.rollback()
            connection.close()

            val firstBody = first.get(10, TimeUnit.SECONDS).andExpect { status { isCreated() } }.body()
            val secondBody =
                second
                    .get(10, TimeUnit.SECONDS)
                    .andExpect {
                        status { isCreated() }
                        header { string("Idempotent-Replayed", "true") }
                    }.body()
            assertThat(secondBody).isEqualTo(firstBody)
        } finally {
            if (!connection.isClosed) {
                connection.rollback()
                connection.close()
            }
        }
        assertThat(expenseCount()).isEqualTo(1)
    }

    @Test
    fun `two requests with an expired key at the same moment save once more`() {
        val key = UUID.randomUUID()
        addExpense(ama, key)
        jdbcTemplate.update("UPDATE idempotency_keys SET created_at = now() - interval '25 hours' WHERE idempotency_key = ?", key)
        val connection = lockGroup()
        try {
            val first = executor.submit<ResultActionsDsl> { addExpense(ama, key, title = "Lunch") }
            Thread.sleep(500)
            val second = executor.submit<ResultActionsDsl> { addExpense(ama, key, title = "Lunch") }
            Thread.sleep(500)
            assertFalse(first.isDone || second.isDone, "Both requests should be waiting")

            connection.rollback()
            connection.close()

            val firstBody =
                first
                    .get(10, TimeUnit.SECONDS)
                    .andExpect {
                        status { isCreated() }
                        header { doesNotExist("Idempotent-Replayed") }
                    }.body()
            val secondBody =
                second
                    .get(10, TimeUnit.SECONDS)
                    .andExpect {
                        status { isCreated() }
                        header { string("Idempotent-Replayed", "true") }
                    }.body()
            assertThat(secondBody).isEqualTo(firstBody)
        } finally {
            if (!connection.isClosed) {
                connection.rollback()
                connection.close()
            }
        }
        assertThat(expenseCount()).isEqualTo(2)
    }

    @Test
    fun `an expired key is treated as new`() {
        val key = UUID.randomUUID()
        addExpense(ama, key)
        jdbcTemplate.update(
            "UPDATE idempotency_keys SET created_at = now() - interval '25 hours' WHERE idempotency_key = ?",
            key,
        )

        addExpense(ama, key, title = "Lunch").andExpect {
            status { isCreated() }
            header { doesNotExist("Idempotent-Replayed") }
        }
        assertThat(expenseCount()).isEqualTo(2)
    }

    @Test
    fun `the clean-up job deletes expired keys and keeps fresh ones`() {
        val fresh = UUID.randomUUID()
        val expired = UUID.randomUUID()
        addExpense(ama, fresh)
        addExpense(ama, expired, title = "Lunch")
        jdbcTemplate.update(
            "UPDATE idempotency_keys SET created_at = now() - interval '25 hours' WHERE idempotency_key = ?",
            expired,
        )

        cleanupJob.deleteExpiredKeys()

        assertThat(count("SELECT COUNT(*) FROM idempotency_keys WHERE idempotency_key = ?", fresh)).isEqualTo(1)
        assertThat(count("SELECT COUNT(*) FROM idempotency_keys WHERE idempotency_key = ?", expired)).isZero()
    }

    private fun addExpense(
        user: TestUser,
        key: UUID?,
        title: String = "Dinner",
        amount: Long = 900,
        groupId: UUID = group.id,
    ): ResultActionsDsl =
        mockMvc.post("/api/v1/groups/$groupId/expenses") {
            header("Authorization", user.bearer)
            key?.let { header("Idempotency-Key", it.toString()) }
            contentType = MediaType.APPLICATION_JSON
            content = body(title, amount)
        }

    private fun body(
        title: String = "Dinner",
        amount: Long = 900,
    ) = """
        {"title": "$title", "amount": $amount, "payers": [{"userId": "${ama.id}"}], "expenseDate": "${LocalDate.now()}",
         "splitType": "EQUAL", "splits": [{"userId": "${ama.id}"}, {"userId": "${kofi.id}"}]}
        """.trimIndent()

    private fun ResultActionsDsl.body(): String = andReturn().response.contentAsString

    private fun expenseCount(): Int = count("SELECT COUNT(*) FROM expenses WHERE group_id = ?", group.id)

    private fun count(
        sql: String,
        vararg args: Any,
    ): Int = jdbcTemplate.queryForObject(sql, Int::class.java, *args)!!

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
