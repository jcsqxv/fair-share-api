package com.devspace.fairshareapi.expenses.repository

import com.devspace.fairshareapi.BaseIntegrationTest
import com.devspace.fairshareapi.users.domain.User
import com.devspace.fairshareapi.users.repository.UserRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.core.io.ClassPathResource
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.init.ScriptUtils
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * Flyway applies V33 once at startup, before any test data exists, so this test
 * re-runs the script against rows inserted here. The script is idempotent.
 */
@Transactional
class ExpenseReplayCreatorMigrationTest : BaseIntegrationTest() {
    @Autowired
    lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    lateinit var userRepository: UserRepository

    @Test
    fun `V33 turns a stored creator id into a person and leaves other responses alone`() {
        val ama = userRepository.saveAndFlush(User(email = "ama-${UUID.randomUUID()}@example.com", displayName = "Ama"))
        val person = """{"id": "${ama.id}", "avatarUrl": null, "displayName": "Ama"}"""
        val old = insertKey(ama, "EXPENSE_CREATE", """{"title": "Dinner", "createdBy": "${ama.id}"}""")
        val converted = insertKey(ama, "EXPENSE_CREATE", """{"title": "Lunch", "createdBy": $person}""")
        val settlement = insertKey(ama, "SETTLEMENT_CREATE", "\"${UUID.randomUUID()}\"")
        val settlementBefore = response(settlement)

        runMigration()
        runMigration()

        assertSameJson(response(old), """{"title": "Dinner", "createdBy": $person}""")
        assertSameJson(response(converted), """{"title": "Lunch", "createdBy": $person}""")
        assertThat(response(settlement)).isEqualTo(settlementBefore)
    }

    private fun runMigration() {
        jdbcTemplate.execute { connection: java.sql.Connection ->
            ScriptUtils.executeSqlScript(connection, ClassPathResource("db/migration/V33__expense_replay_creator.sql"))
        }
    }

    private fun insertKey(
        user: User,
        scope: String,
        response: String,
    ): UUID {
        val key = UUID.randomUUID()
        jdbcTemplate.update(
            "INSERT INTO idempotency_keys (user_id, idempotency_key, scope, request_hash, response) VALUES (?, ?, ?, ?, ?::jsonb)",
            user.id,
            key,
            scope,
            "0".repeat(64),
            response,
        )
        return key
    }

    private fun response(key: UUID): String =
        jdbcTemplate.queryForObject(
            "SELECT response::text FROM idempotency_keys WHERE idempotency_key = ?",
            String::class.java,
            key,
        )!!

    private fun assertSameJson(
        actual: String,
        expected: String,
    ) = assertThat(jdbcTemplate.queryForObject("SELECT ?::jsonb = ?::jsonb", Boolean::class.java, actual, expected))
        .`as`("%s should equal %s", actual, expected)
        .isTrue()
}
