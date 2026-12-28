package com.devspace.fairshareapi.expenses.repository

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
import java.util.UUID
import javax.sql.DataSource

/** V35 records who deleted an expense. This test migrates a separate schema, with expenses deleted before it. */
class ExpenseDeletedByMigrationTest : BaseIntegrationTest() {
    @Autowired
    private lateinit var dataSource: DataSource

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    private val schema = "v35_migration_test"
    private val ama = UUID.randomUUID()
    private val kofi = UUID.randomUUID()
    private val group = UUID.randomUUID()

    @AfterEach
    fun dropSchema() {
        jdbcTemplate.execute("DROP SCHEMA IF EXISTS $schema CASCADE")
    }

    @Test
    fun `older deleted expenses get whoever last deleted them, where the activity says so`() {
        migrateTo("34")
        inSchema {
            jdbcTemplate.update("INSERT INTO users (id, email, display_name) VALUES (?, 'ama@example.com', 'Ama')", ama)
            jdbcTemplate.update("INSERT INTO users (id, email, display_name) VALUES (?, 'kofi@example.com', 'Kofi')", kofi)
            jdbcTemplate.update("INSERT INTO groups (id, name, currency, created_by) VALUES (?, 'Flat 4', 'USD', ?)", group, ama)
        }
        val recorded = expense(deleted = true)
        val unrecorded = expense(deleted = true)
        val byNobodyKnown = expense(deleted = true)
        val kept = expense(deleted = false)
        activity(recorded, "EXPENSE_DELETED", ama, "2026-03-01")
        activity(recorded, "EXPENSE_DELETED", kofi, "2026-04-01")
        activity(recorded, "EXPENSE_UPDATED", ama, "2026-05-01")
        activity(byNobodyKnown, "EXPENSE_DELETED", UUID.randomUUID(), "2026-03-01")
        activity(kept, "EXPENSE_DELETED", ama, "2026-03-01")

        migrateTo("35")

        assertThat(deletedBy(recorded)).isEqualTo(kofi)
        listOf(unrecorded, byNobodyKnown, kept).forEach { assertThat(deletedBy(it)).isNull() }
        // Only a deleted expense can say who deleted it
        assertThrows<DataAccessException> { inSchema { jdbcTemplate.update("UPDATE expenses SET deleted_by = ? WHERE id = ?", ama, kept) } }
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

    private fun expense(deleted: Boolean): UUID {
        val id = UUID.randomUUID()
        inSchema {
            jdbcTemplate.update(
                """
                INSERT INTO expenses (id, group_id, title, amount, split_type, created_by, original_currency, original_amount,
                                      exchange_rate, rate_date, deleted_at)
                VALUES (?, ?, 'Dinner', 500, 'EXACT', ?, 'USD', 500, 1, CURRENT_DATE, CASE WHEN ? THEN now() END)
                """.trimIndent(),
                id,
                group,
                ama,
                deleted,
            )
            jdbcTemplate.update(
                "INSERT INTO expense_payers (id, expense_id, user_id, amount, original_amount) VALUES (?, ?, ?, 500, 500)",
                UUID.randomUUID(),
                id,
                ama,
            )
            jdbcTemplate.update(
                """
                INSERT INTO expense_splits (id, expense_id, user_id, amount, original_amount, target_currency, exchange_rate)
                VALUES (?, ?, ?, 500, 500, 'USD', 1)
                """.trimIndent(),
                UUID.randomUUID(),
                id,
                ama,
            )
        }
        return id
    }

    private fun activity(
        expense: UUID,
        action: String,
        actor: UUID,
        day: String,
    ) = inSchema {
        jdbcTemplate.update(
            """
            INSERT INTO audit_logs (id, "timestamp", actor_id, group_id, action, resource_type, resource_id)
            VALUES (?, ?::timestamptz, ?, ?, ?, 'EXPENSE', ?)
            """.trimIndent(),
            UUID.randomUUID(),
            "$day 12:00:00+00",
            actor,
            group,
            action,
            expense,
        )
    }

    private fun deletedBy(expense: UUID): UUID? =
        jdbcTemplate.queryForObject("SELECT deleted_by FROM $schema.expenses WHERE id = ?", UUID::class.java, expense)

    private fun inSchema(changes: () -> Unit) {
        transactionTemplate.executeWithoutResult {
            jdbcTemplate.execute("SET LOCAL search_path TO $schema")
            changes()
        }
    }
}
