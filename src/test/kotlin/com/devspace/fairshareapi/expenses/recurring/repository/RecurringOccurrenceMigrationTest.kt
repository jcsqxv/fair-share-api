package com.devspace.fairshareapi.expenses.recurring.repository

import com.devspace.fairshareapi.BaseIntegrationTest
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate
import java.util.UUID
import javax.sql.DataSource

/**
 * V21 links an expense to the recurring expense that created it, and the day it fell due (FS-067). This
 * test migrates a separate schema to V21 and checks the rules the database keeps.
 */
class RecurringOccurrenceMigrationTest : BaseIntegrationTest() {
    @Autowired
    private lateinit var dataSource: DataSource

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    private val schema = "v21_migration_test"
    private val ama = UUID.randomUUID()
    private val group = UUID.randomUUID()
    private val template = UUID.randomUUID()

    @BeforeEach
    fun migrate() {
        Flyway
            .configure()
            .dataSource(dataSource)
            .schemas(schema)
            .locations("classpath:db/migration")
            .target("21")
            .load()
            .migrate()
        inSchema {
            jdbcTemplate.update("INSERT INTO users (id, email, display_name) VALUES (?, 'ama@example.com', 'Ama')", ama)
            jdbcTemplate.update("INSERT INTO groups (id, name, currency, created_by) VALUES (?, 'Flat', 'USD', ?)", group, ama)
            jdbcTemplate.update(
                """
                INSERT INTO recurring_expenses
                    (id, group_id, created_by, title, amount, currency, split_type, each_paid_own_share,
                     frequency, day_of_month, start_date, next_due_date)
                VALUES (?, ?, ?, 'Rent', 120000, 'USD', 'EQUAL', false, 'MONTHLY', 1, current_date, current_date)
                """.trimIndent(),
                template,
                group,
                ama,
            )
        }
    }

    @AfterEach
    fun dropSchema() {
        jdbcTemplate.execute("DROP SCHEMA IF EXISTS $schema CASCADE")
    }

    @Test
    fun `an expense is created once per template and due date, even after it is deleted`() {
        inSchema { expense(template = "'$template'", occurrence = "current_date") }

        assertThrows<DataAccessException> { inSchema { expense(template = "'$template'", occurrence = "current_date") } }
        inSchema { jdbcTemplate.update("UPDATE expenses SET deleted_at = now()") }
        assertThrows<DataAccessException> { inSchema { expense(template = "'$template'", occurrence = "current_date") } }
        assertDoesNotThrow { inSchema { expense(template = "'$template'", occurrence = "current_date + 7") } }
    }

    @Test
    fun `an expense has both a template and a due date, or neither`() {
        assertThrows<DataAccessException> { inSchema { expense(template = "'$template'", occurrence = "NULL") } }
        assertThrows<DataAccessException> { inSchema { expense(template = "NULL", occurrence = "current_date") } }
        assertThrows<DataAccessException> { inSchema { expense(template = "'${UUID.randomUUID()}'", occurrence = "current_date") } }
        assertDoesNotThrow {
            inSchema {
                expense(template = "NULL", occurrence = "NULL")
                expense(template = "NULL", occurrence = "NULL")
            }
        }
    }

    private fun expense(
        template: String,
        occurrence: String,
    ) {
        // The database checks at commit that an expense's payers and splits add up to it
        val id = UUID.randomUUID()
        jdbcTemplate.update(
            """
            INSERT INTO expenses (id, group_id, title, amount, split_type, created_by,
                                  original_currency, original_amount, exchange_rate, rate_date,
                                  recurring_expense_id, occurrence_date)
            VALUES (?, ?, 'Rent', 120000, 'EQUAL', ?, 'USD', 120000, 1, CURRENT_DATE, $template::uuid, $occurrence)
            """.trimIndent(),
            id,
            group,
            ama,
        )
        jdbcTemplate.update(
            "INSERT INTO expense_payers (id, expense_id, user_id, amount, original_amount) VALUES (?, ?, ?, 120000, 120000)",
            UUID.randomUUID(),
            id,
            ama,
        )
        jdbcTemplate.update(
            """
            INSERT INTO expense_splits (id, expense_id, user_id, amount, target_currency, exchange_rate, original_amount)
            VALUES (?, ?, ?, 120000, 'USD', 1, 120000)
            """.trimIndent(),
            UUID.randomUUID(),
            id,
            ama,
        )
    }

    private fun inSchema(changes: () -> Unit) {
        transactionTemplate.executeWithoutResult {
            jdbcTemplate.execute("SET LOCAL search_path TO $schema")
            changes()
        }
    }
}
