package com.devspace.fairshareapi.expenses.repository

import com.devspace.fairshareapi.BaseIntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID
import javax.sql.DataSource

/**
 * Flyway applies V12 once at startup, before any test data exists. This test migrates a separate
 * schema to V11, inserts expenses as they were stored before V12, then applies V12 and checks the
 * backfill.
 */
class ExpenseCurrencyMigrationTest : BaseIntegrationTest() {
    @Autowired
    private lateinit var dataSource: DataSource

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    private val schema = "v12_migration_test"

    @AfterEach
    fun dropSchema() {
        jdbcTemplate.execute("DROP SCHEMA IF EXISTS $schema CASCADE")
    }

    @Test
    fun `V12 records existing expenses as in the group's currency at a rate of 1`() {
        migrate("11")
        val userId = UUID.randomUUID()
        val groupId = UUID.randomUUID()
        val expenseId = UUID.randomUUID()
        val expenseDate = LocalDate.of(2026, 3, 14)
        jdbcTemplate.update(
            "INSERT INTO $schema.users (id, email, display_name) VALUES (?, 'a@example.com', 'Ama')",
            userId,
        )
        jdbcTemplate.update(
            "INSERT INTO $schema.groups (id, name, currency, created_by) VALUES (?, 'Trip', 'GHS', ?)",
            groupId,
            userId,
        )
        jdbcTemplate.update(
            """
            INSERT INTO $schema.expenses (id, group_id, payer_id, title, amount, split_type, expense_date, created_by)
            VALUES (?, ?, ?, 'Dinner', 237579, 'EXACT', ?, ?)
            """.trimIndent(),
            expenseId,
            groupId,
            userId,
            expenseDate,
            userId,
        )
        jdbcTemplate.update(
            """
            INSERT INTO $schema.expense_splits (id, expense_id, user_id, amount, target_currency, exchange_rate)
            VALUES (?, ?, ?, 237579, 'GHS', 1)
            """.trimIndent(),
            UUID.randomUUID(),
            expenseId,
            userId,
        )

        migrate("12")

        val expense =
            jdbcTemplate.queryForMap(
                "SELECT original_currency, original_amount, exchange_rate, rate_date FROM $schema.expenses WHERE id = ?",
                expenseId,
            )
        assertThat(expense["original_currency"]).isEqualTo("GHS")
        assertThat(expense["original_amount"]).isEqualTo(237579L)
        assertThat(expense["exchange_rate"] as BigDecimal).isEqualByComparingTo(BigDecimal.ONE)
        assertThat((expense["rate_date"] as java.sql.Date).toLocalDate()).isEqualTo(expenseDate)

        val splitOriginal =
            jdbcTemplate.queryForObject(
                "SELECT original_amount FROM $schema.expense_splits WHERE expense_id = ?",
                Long::class.java,
                expenseId,
            )
        assertThat(splitOriginal).isEqualTo(237579L)

        val splitRateScale =
            jdbcTemplate.queryForObject(
                """
                SELECT numeric_scale FROM information_schema.columns
                WHERE table_schema = ? AND table_name = 'expense_splits' AND column_name = 'exchange_rate'
                """.trimIndent(),
                Int::class.java,
                schema,
            )
        assertThat(splitRateScale).isEqualTo(10)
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
