package com.devspace.fairshareapi.expenses.repository

import com.devspace.fairshareapi.BaseIntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate
import java.util.UUID
import javax.sql.DataSource

/** V35 adds an expense's photos. Runs in a schema of its own, filled as it was before. */
class ExpensePhotoMigrationTest : BaseIntegrationTest() {
    @Autowired
    private lateinit var dataSource: DataSource

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    private val schema = "expense_photo_migration_test"
    private val ama = UUID.randomUUID()

    @BeforeEach
    fun setUp() {
        migrate("34")
        inSchema {
            jdbcTemplate.update("INSERT INTO users (id, email, display_name) VALUES (?, 'ama@example.com', 'Ama')", ama)
        }
    }

    @AfterEach
    fun dropSchema() {
        jdbcTemplate.execute("DROP SCHEMA IF EXISTS $schema CASCADE")
    }

    @Test
    fun `replies stored for retries of adding an expense get an empty list of photos`() {
        val expense = storeReply("EXPENSE_CREATE", """{"title": "Dinner", "receiptUrl": null}""")
        val unfinished = storeReply("EXPENSE_CREATE", null)
        val recurring = storeReply("RECURRING_EXPENSE_CREATE", """{"title": "Rent"}""")
        val settlement = storeReply("SETTLEMENT_CREATE", "\"${UUID.randomUUID()}\"")
        val settlementBefore = reply(settlement)

        migrate("35")

        assertThat(reply(expense)).contains("\"photos\": []").contains("Dinner")
        assertThat(reply(unfinished)).isNull()
        assertThat(reply(recurring)).isEqualTo("""{"title": "Rent"}""")
        assertThat(reply(settlement)).isEqualTo(settlementBefore)
    }

    private fun storeReply(
        scope: String,
        response: String?,
    ): UUID {
        val key = UUID.randomUUID()
        inSchema {
            jdbcTemplate.update(
                "INSERT INTO idempotency_keys (user_id, idempotency_key, scope, request_hash, response) VALUES (?, ?, ?, ?, ?::jsonb)",
                ama,
                key,
                scope,
                "0".repeat(64),
                response,
            )
        }
        return key
    }

    private fun reply(key: UUID): String? =
        jdbcTemplate.queryForObject(
            "SELECT response::text FROM $schema.idempotency_keys WHERE idempotency_key = ?",
            String::class.java,
            key,
        )

    private fun inSchema(changes: () -> Unit) {
        transactionTemplate.executeWithoutResult {
            jdbcTemplate.execute("SET LOCAL search_path TO $schema")
            changes()
        }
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
