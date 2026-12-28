package com.devspace.fairshareapi.expenses.repository

import com.devspace.fairshareapi.BaseIntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate
import java.util.UUID
import javax.sql.DataSource

/** V39 gives expenses and recurring expenses a version. This test migrates a separate schema that has some already. */
class EditVersionMigrationTest : BaseIntegrationTest() {
    @Autowired
    private lateinit var dataSource: DataSource

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    private val schema = "v39_migration_test"

    @AfterEach
    fun dropSchema() {
        jdbcTemplate.execute("DROP SCHEMA IF EXISTS $schema CASCADE")
    }

    @Test
    fun `what is already there starts at version 1`() {
        migrateTo("38")
        val ama = UUID.randomUUID()
        val group = UUID.randomUUID()
        val expense = UUID.randomUUID()
        transactionTemplate.executeWithoutResult {
            jdbcTemplate.execute("SET LOCAL search_path TO $schema")
            jdbcTemplate.update("INSERT INTO users (id, email, display_name) VALUES (?, 'ama@example.com', 'Ama')", ama)
            jdbcTemplate.update("INSERT INTO groups (id, name, currency, created_by) VALUES (?, 'Flat 4', 'USD', ?)", group, ama)
            jdbcTemplate.update(
                """
                INSERT INTO recurring_expenses (id, group_id, created_by, title, amount, currency, split_type, each_paid_own_share,
                                                frequency, day_of_month, start_date, next_due_date)
                VALUES (?, ?, ?, 'Rent', 500, 'USD', 'EQUAL', false, 'MONTHLY', 1, current_date, current_date)
                """.trimIndent(),
                UUID.randomUUID(),
                group,
                ama,
            )
            jdbcTemplate.update(
                """
                INSERT INTO expenses (id, group_id, title, amount, split_type, created_by, original_currency, original_amount,
                                      exchange_rate, rate_date)
                VALUES (?, ?, 'Dinner', 500, 'EXACT', ?, 'USD', 500, 1, CURRENT_DATE)
                """.trimIndent(),
                expense,
                group,
                ama,
            )
            jdbcTemplate.update(
                "INSERT INTO expense_payers (id, expense_id, user_id, amount, original_amount) VALUES (?, ?, ?, 500, 500)",
                UUID.randomUUID(),
                expense,
                ama,
            )
            jdbcTemplate.update(
                """
                INSERT INTO expense_splits (id, expense_id, user_id, amount, original_amount, target_currency, exchange_rate)
                VALUES (?, ?, ?, 500, 500, 'USD', 1)
                """.trimIndent(),
                UUID.randomUUID(),
                expense,
                ama,
            )
        }

        migrateTo("39")

        listOf("expenses", "recurring_expenses").forEach { table ->
            assertThat(jdbcTemplate.queryForList("SELECT version FROM $schema.$table", Long::class.java)).`as`(table).containsExactly(1L)
        }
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
}
