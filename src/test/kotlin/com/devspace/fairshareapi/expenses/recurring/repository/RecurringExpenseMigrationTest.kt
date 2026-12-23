package com.devspace.fairshareapi.expenses.recurring.repository

import com.devspace.fairshareapi.BaseIntegrationTest
import org.assertj.core.api.Assertions.assertThat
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
 * V20 stores recurring expenses (FS-067): a template with its schedule, payers and splits. This test
 * migrates a separate schema to V20 and checks the rules the database keeps.
 */
class RecurringExpenseMigrationTest : BaseIntegrationTest() {
    @Autowired
    private lateinit var dataSource: DataSource

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    private val schema = "v20_migration_test"
    private val ama = UUID.randomUUID()
    private val kofi = UUID.randomUUID()
    private val group = UUID.randomUUID()

    @BeforeEach
    fun migrate() {
        Flyway
            .configure()
            .dataSource(dataSource)
            .schemas(schema)
            .locations("classpath:db/migration")
            .target("20")
            .load()
            .migrate()
        inSchema {
            jdbcTemplate.update("INSERT INTO users (id, email, display_name) VALUES (?, 'ama@example.com', 'Ama')", ama)
            jdbcTemplate.update("INSERT INTO users (id, email, display_name) VALUES (?, 'kofi@example.com', 'Kofi')", kofi)
            jdbcTemplate.update("INSERT INTO groups (id, name, currency, created_by) VALUES (?, 'Flat', 'USD', ?)", group, ama)
        }
    }

    @AfterEach
    fun dropSchema() {
        jdbcTemplate.execute("DROP SCHEMA IF EXISTS $schema CASCADE")
    }

    @Test
    fun `a template stores its schedule, payers and splits in order`() {
        val id = UUID.randomUUID()
        inSchema {
            template(id = id)
            payer(id, 0, ama, null)
            share(id, 0, kofi, null)
            share(id, 1, ama, null)
        }

        inSchema {
            assertThat(
                jdbcTemplate.queryForList(
                    "SELECT user_id FROM recurring_expense_splits WHERE recurring_expense_id = ? ORDER BY position",
                    UUID::class.java,
                    id,
                ),
            ).containsExactly(kofi, ama)
        }
    }

    @Test
    fun `a monthly template has a day from 1 to 28 and a weekly one has none`() {
        listOf("'MONTHLY', NULL", "'MONTHLY', 0", "'MONTHLY', 29", "'WEEKLY', 1", "'DAILY', NULL").forEach { schedule ->
            assertThrows<DataAccessException>(schedule) { inSchema { template(schedule = schedule) } }
        }
        assertDoesNotThrow {
            inSchema {
                template(schedule = "'MONTHLY', 1")
                template(schedule = "'MONTHLY', 28")
                template(schedule = "'WEEKLY', NULL")
            }
        }
    }

    @Test
    fun `only an active template has a next due date, and it ends on or after it starts`() {
        assertThrows<DataAccessException> { inSchema { template(status = "'ACTIVE'", nextDue = "NULL") } }
        listOf("'PAUSED'", "'ENDED'").forEach { status ->
            assertThrows<DataAccessException>(status) { inSchema { template(status = status, nextDue = "current_date") } }
        }
        assertThrows<DataAccessException> { inSchema { template(endDate = "current_date - 1") } }
        assertThrows<DataAccessException> { inSchema { template(status = "'ACTIVE'", reason = "'A member left'") } }
        assertThrows<DataAccessException> { inSchema { template(amount = 0) } }
        assertDoesNotThrow {
            inSchema {
                template(endDate = "current_date")
                template(status = "'PAUSED'", nextDue = "NULL", reason = "'A member left'")
                template(status = "'ENDED'", nextDue = "NULL")
            }
        }
    }

    @Test
    fun `a person is a payer or a split of a template once, with a positive amount if any`() {
        val id = UUID.randomUUID()
        inSchema {
            template(id = id)
            payer(id, 0, ama, 100)
            share(id, 0, kofi, null)
        }

        assertThrows<DataAccessException> { inSchema { payer(id, 1, ama, 100) } }
        assertThrows<DataAccessException> { inSchema { payer(id, 0, kofi, 100) } }
        assertThrows<DataAccessException> { inSchema { share(id, 1, ama, 0) } }
        assertThrows<DataAccessException> { inSchema { share(id, 1, kofi, null) } }
        assertDoesNotThrow { inSchema { share(id, 1, ama, 50) } }

        // Deleting a template row removes its payers and splits with it
        inSchema { jdbcTemplate.update("DELETE FROM recurring_expenses WHERE id = ?", id) }
        inSchema {
            assertThat(
                jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM recurring_expense_splits WHERE recurring_expense_id = ?",
                    Long::class.java,
                    id,
                ),
            ).isZero()
        }
    }

    private fun template(
        id: UUID = UUID.randomUUID(),
        schedule: String = "'MONTHLY', 1",
        status: String = "'ACTIVE'",
        nextDue: String = "current_date",
        endDate: String = "NULL",
        reason: String = "NULL",
        amount: Long = 120000,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO recurring_expenses
                (id, group_id, created_by, title, amount, currency, split_type, each_paid_own_share,
                 frequency, day_of_month, start_date, end_date, next_due_date, status, paused_reason)
            VALUES (?, ?, ?, 'Rent', $amount, 'USD', 'EQUAL', false, $schedule, current_date, $endDate, $nextDue, $status, $reason)
            """.trimIndent(),
            id,
            group,
            ama,
        )
    }

    private fun payer(
        template: UUID,
        position: Int,
        user: UUID,
        amount: Long?,
    ) {
        jdbcTemplate.update(
            "INSERT INTO recurring_expense_payers (recurring_expense_id, position, user_id, amount) VALUES (?, ?, ?, ?)",
            template,
            position,
            user,
            amount,
        )
    }

    private fun share(
        template: UUID,
        position: Int,
        user: UUID,
        amount: Long?,
    ) {
        jdbcTemplate.update(
            "INSERT INTO recurring_expense_splits (recurring_expense_id, position, user_id, amount) VALUES (?, ?, ?, ?)",
            template,
            position,
            user,
            amount,
        )
    }

    private fun inSchema(changes: () -> Unit) {
        transactionTemplate.executeWithoutResult {
            jdbcTemplate.execute("SET LOCAL search_path TO $schema")
            changes()
        }
    }
}
