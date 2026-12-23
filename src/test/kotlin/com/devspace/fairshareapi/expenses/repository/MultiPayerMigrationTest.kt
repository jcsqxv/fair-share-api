package com.devspace.fairshareapi.expenses.repository

import com.devspace.fairshareapi.BaseIntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.AfterEach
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
 * V16 moves who paid into expense_payers (FS-066), and makes the database check that an expense's
 * payers and its shares each add up to its total whenever either side changes. This test migrates a
 * separate schema to V15, inserts expenses as they were stored before V16, then applies V16.
 */
class MultiPayerMigrationTest : BaseIntegrationTest() {
    @Autowired
    private lateinit var dataSource: DataSource

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    private val schema = "v16_migration_test"
    private val ama = UUID.randomUUID()
    private val kofi = UUID.randomUUID()
    private val group = UUID.randomUUID()

    @AfterEach
    fun dropSchema() {
        jdbcTemplate.execute("DROP SCHEMA IF EXISTS $schema CASCADE")
    }

    @Test
    fun `V16 records each existing expense's payer as having paid all of it`() {
        migrate("15")
        addPeople()
        val live = UUID.randomUUID()
        val deleted = UUID.randomUUID()
        inSchema {
            jdbcTemplate.update(
                """
                INSERT INTO expenses (id, group_id, payer_id, title, amount, split_type, created_by, deleted_at,
                                      original_currency, original_amount, exchange_rate, rate_date)
                VALUES (?, ?, ?, 'Dinner', 900, 'EQUAL', ?, NULL, 'EUR', 830, 1.0843, CURRENT_DATE),
                       (?, ?, ?, 'Taxi', 300, 'EQUAL', ?, now(), 'USD', 300, 1, CURRENT_DATE)
                """.trimIndent(),
                live,
                group,
                ama,
                ama,
                deleted,
                group,
                kofi,
                ama,
            )
            addShare(live, ama, 900)
            addShare(deleted, kofi, 300)
        }

        migrate("16")

        val payers =
            jdbcTemplate.queryForList("SELECT expense_id, user_id, amount, original_amount FROM $schema.expense_payers")
        assertThat(payers).containsExactlyInAnyOrder(
            mapOf("expense_id" to live, "user_id" to ama, "amount" to 900L, "original_amount" to 830L),
            mapOf("expense_id" to deleted, "user_id" to kofi, "amount" to 300L, "original_amount" to 300L),
        )
        val payerColumn =
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = ? AND table_name = 'expenses' AND column_name = 'payer_id'",
                Int::class.java,
                schema,
            )
        assertThat(payerColumn).isZero()
    }

    @Test
    fun `an expense whose payers and shares add up is accepted, and can be removed whole`() {
        migrate("16")
        addPeople()
        val id = UUID.randomUUID()

        assertDoesNotThrow {
            inSchema {
                addExpense(id, 900)
                addPayer(id, ama, 600)
                addPayer(id, kofi, 300)
                addShare(id, ama, 450)
                addShare(id, kofi, 450)
            }
        }
        assertDoesNotThrow { inSchema { jdbcTemplate.update("DELETE FROM expenses WHERE id = ?", id) } }
    }

    @Test
    fun `an expense with no payers, or payers that don't add up, is refused`() {
        migrate("16")
        addPeople()

        assertRefused("sum of payers") {
            val id = UUID.randomUUID()
            addExpense(id, 900)
            addShare(id, ama, 900)
        }
        assertRefused("sum of payers") {
            val id = UUID.randomUUID()
            addExpense(id, 900)
            addPayer(id, ama, 600)
            addShare(id, ama, 900)
        }
    }

    @Test
    fun `an expense with no shares is refused`() {
        migrate("16")
        addPeople()

        assertRefused("sum of splits") {
            val id = UUID.randomUUID()
            addExpense(id, 900)
            addPayer(id, ama, 900)
        }
    }

    @Test
    fun `removing a payer or a share, or changing the total on its own, is refused`() {
        migrate("16")
        addPeople()
        val id = UUID.randomUUID()
        inSchema {
            addExpense(id, 900)
            addPayer(id, ama, 600)
            addPayer(id, kofi, 300)
            addShare(id, ama, 450)
            addShare(id, kofi, 450)
        }

        assertRefused("sum of payers") { jdbcTemplate.update("DELETE FROM expense_payers WHERE expense_id = ? AND user_id = ?", id, kofi) }
        assertRefused("sum of splits") { jdbcTemplate.update("DELETE FROM expense_splits WHERE expense_id = ? AND user_id = ?", id, kofi) }
        assertRefused("does not match") { jdbcTemplate.update("UPDATE expenses SET amount = 1000 WHERE id = ?", id) }
        assertRefused("unique") { addPayer(id, ama, 1) }
        assertRefused("chk_expense_payers_amount_positive") {
            jdbcTemplate.update("UPDATE expense_payers SET amount = 0 WHERE expense_id = ? AND user_id = ?", id, kofi)
        }
    }

    private fun assertRefused(
        message: String,
        changes: () -> Unit,
    ) {
        val error = assertThrows<DataAccessException> { inSchema(changes) }
        assertThat(error.mostSpecificCause.message).containsIgnoringCase(message)
    }

    /** Runs [changes] in one transaction against the test schema, checking the deferred constraints before it ends. */
    private fun inSchema(changes: () -> Unit) {
        transactionTemplate.executeWithoutResult {
            jdbcTemplate.execute("SET LOCAL search_path TO $schema")
            changes()
            jdbcTemplate.execute("SET CONSTRAINTS ALL IMMEDIATE")
        }
    }

    private fun addPeople() {
        inSchema {
            jdbcTemplate.update("INSERT INTO users (id, email, display_name) VALUES (?, 'ama@example.com', 'Ama')", ama)
            jdbcTemplate.update("INSERT INTO users (id, email, display_name) VALUES (?, 'kofi@example.com', 'Kofi')", kofi)
            jdbcTemplate.update("INSERT INTO groups (id, name, currency, created_by) VALUES (?, 'Flat', 'USD', ?)", group, ama)
        }
    }

    private fun addExpense(
        id: UUID,
        amount: Long,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO expenses (id, group_id, title, amount, split_type, created_by,
                                  original_currency, original_amount, exchange_rate, rate_date)
            VALUES (?, ?, 'Rent', ?, 'EXACT', ?, 'USD', ?, 1, CURRENT_DATE)
            """.trimIndent(),
            id,
            group,
            amount,
            ama,
            amount,
        )
    }

    private fun addPayer(
        expenseId: UUID,
        userId: UUID,
        amount: Long,
    ) {
        jdbcTemplate.update(
            "INSERT INTO expense_payers (id, expense_id, user_id, amount, original_amount) VALUES (?, ?, ?, ?, ?)",
            UUID.randomUUID(),
            expenseId,
            userId,
            amount,
            amount,
        )
    }

    private fun addShare(
        expenseId: UUID,
        userId: UUID,
        amount: Long,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO expense_splits (id, expense_id, user_id, amount, target_currency, exchange_rate, original_amount)
            VALUES (?, ?, ?, ?, 'USD', 1, ?)
            """.trimIndent(),
            UUID.randomUUID(),
            expenseId,
            userId,
            amount,
            amount,
        )
    }

    private fun migrate(target: String) {
        Flyway
            .configure()
            .dataSource(dataSource)
            .schemas(schema)
            .locations("classpath:db/migration")
            .target(target)
            .load()
            .migrate()
    }
}
