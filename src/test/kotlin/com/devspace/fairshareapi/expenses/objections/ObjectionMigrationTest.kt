package com.devspace.fairshareapi.expenses.objections

import com.devspace.fairshareapi.BaseIntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.time.Instant
import java.util.UUID
import javax.sql.DataSource

/** V42 adds what is on hold to shares and payers. This test migrates a separate schema that is well filled already. */
class ObjectionMigrationTest : BaseIntegrationTest() {
    @Autowired
    private lateinit var dataSource: DataSource

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    private val schema = "v42_migration_test"

    @AfterEach
    fun dropSchema() {
        jdbcTemplate.execute("DROP SCHEMA IF EXISTS $schema CASCADE")
    }

    @Test
    fun `a filled database is migrated quickly, with nothing on hold and nobody settled up`() {
        migrateTo("41")
        fill()

        val start = Instant.now()
        migrateTo("42")

        assertThat(Duration.between(start, Instant.now())).isLessThan(Duration.ofSeconds(20))
        listOf("expense_splits", "expense_payers").forEach { table ->
            assertThat(count("$table WHERE on_hold = 0 AND changed_at IS NULL")).`as`(table).isEqualTo(count(table)).isPositive()
        }
        assertThat(count("group_members WHERE settled_up_at IS NOT NULL")).isZero()

        val expense = jdbcTemplate.queryForObject("SELECT id FROM $schema.expenses LIMIT 1", UUID::class.java)!!
        // Both sides, or neither
        assertThrows<DataAccessException> { hold(expense, "expense_splits") }
        assertThrows<DataAccessException> { hold(expense, "expense_payers") }
        hold(expense, "expense_splits", "expense_payers")
        assertThat(count("expense_payers WHERE on_hold > 0")).isEqualTo(1)
    }

    private fun hold(
        expense: UUID,
        vararg tables: String,
    ) = transactionTemplate.executeWithoutResult {
        jdbcTemplate.execute("SET LOCAL search_path TO $schema")
        tables.forEach { jdbcTemplate.update("UPDATE $it SET on_hold = 500 WHERE expense_id = ?", expense) }
    }

    private fun count(from: String): Long = jdbcTemplate.queryForObject("SELECT count(*) FROM $schema.$from", Long::class.java)!!

    /** One group with many expenses of 500, each paid and owed by one person. */
    private fun fill() =
        transactionTemplate.executeWithoutResult {
            jdbcTemplate.execute("SET LOCAL search_path TO $schema")
            // The totals are right, and checking them one row at a time would take most of the test
            jdbcTemplate.execute("SET LOCAL session_replication_role = replica")
            val ama = UUID.randomUUID()
            val group = UUID.randomUUID()
            jdbcTemplate.update("INSERT INTO users (id, email, display_name) VALUES (?, 'ama@example.com', 'Ama')", ama)
            jdbcTemplate.update("INSERT INTO groups (id, name, currency, created_by) VALUES (?, 'Flat 4', 'USD', ?)", group, ama)
            jdbcTemplate.update(
                "INSERT INTO group_members (id, group_id, user_id, role, status) VALUES (gen_random_uuid(), ?, ?, 'ADMIN', 'ACTIVE')",
                group,
                ama,
            )
            jdbcTemplate.update(
                """
                INSERT INTO expenses (id, group_id, title, amount, split_type, created_by, original_currency, original_amount,
                                      exchange_rate, rate_date)
                SELECT gen_random_uuid(), ?, 'Dinner', 500, 'EXACT', ?, 'USD', 500, 1, CURRENT_DATE FROM generate_series(1, $EXPENSES)
                """.trimIndent(),
                group,
                ama,
            )
            jdbcTemplate.update(
                "INSERT INTO expense_payers (id, expense_id, user_id, amount, original_amount) SELECT gen_random_uuid(), id, ?, 500, 500 FROM expenses",
                ama,
            )
            jdbcTemplate.update(
                """
                INSERT INTO expense_splits (id, expense_id, user_id, amount, original_amount, target_currency, exchange_rate)
                SELECT gen_random_uuid(), id, ?, 500, 500, 'USD', 1 FROM expenses
                """.trimIndent(),
                ama,
            )
        }

    private fun migrateTo(version: String) {
        Flyway
            .configure()
            .dataSource(dataSource)
            .schemas(schema)
            .locations("classpath:db/migration")
            .target(version)
            .load()
            .migrate()
    }

    private companion object {
        const val EXPENSES = 100_000
    }
}
