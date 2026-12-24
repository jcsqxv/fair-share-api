package com.devspace.fairshareapi.notifications.repository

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
 * V22 keeps the emails to send (FS-039), written with the change they report and sent by a job. This
 * test migrates a separate schema to V22 and checks the rules the database keeps.
 */
class EmailOutboxMigrationTest : BaseIntegrationTest() {
    @Autowired
    private lateinit var dataSource: DataSource

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    private val schema = "v22_migration_test"
    private val ama = UUID.randomUUID()

    @BeforeEach
    fun migrate() {
        Flyway
            .configure()
            .dataSource(dataSource)
            .schemas(schema)
            .locations("classpath:db/migration")
            .target("22")
            .load()
            .migrate()
        inSchema { jdbcTemplate.update("INSERT INTO users (id, email, display_name) VALUES (?, 'ama@example.com', 'Ama')", ama) }
    }

    @AfterEach
    fun dropSchema() {
        jdbcTemplate.execute("DROP SCHEMA IF EXISTS $schema CASCADE")
    }

    @Test
    fun `a new email is pending, due now, with no attempts`() {
        val id = UUID.randomUUID()
        inSchema { email(id = id) }

        inSchema {
            val row =
                jdbcTemplate.queryForMap(
                    "SELECT status, attempts, next_attempt_at <= now() AS due FROM email_outbox WHERE id = ?",
                    id,
                )
            assertThat(row).isEqualTo(mapOf("status" to "PENDING", "attempts" to 0, "due" to true))
        }
    }

    @Test
    fun `only a sent email has a sent time, and attempts never go below zero`() {
        assertThrows<DataAccessException> { inSchema { email(status = "'SENT'", sentAt = "NULL") } }
        assertThrows<DataAccessException> { inSchema { email(status = "'PENDING'", sentAt = "now()") } }
        assertThrows<DataAccessException> { inSchema { email(status = "'FAILED'", sentAt = "now()") } }
        assertThrows<DataAccessException> { inSchema { email(status = "'QUEUED'", sentAt = "NULL") } }
        assertThrows<DataAccessException> { inSchema { email(attempts = -1) } }
        assertDoesNotThrow {
            inSchema {
                email(status = "'SENT'", sentAt = "now()", attempts = 1)
                email(status = "'FAILED'", sentAt = "NULL", attempts = 6)
            }
        }
    }

    @Test
    fun `a person's emails go with them`() {
        inSchema { email() }

        inSchema { jdbcTemplate.update("DELETE FROM users WHERE id = ?", ama) }

        inSchema { assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM email_outbox", Long::class.java)).isZero() }
    }

    private fun email(
        id: UUID = UUID.randomUUID(),
        status: String = "'PENDING'",
        sentAt: String = "NULL",
        attempts: Int = 0,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO email_outbox (id, user_id, notification_type, subject, body, status, sent_at, attempts)
            VALUES (?, ?, 'EXPENSE_ADDED', 'Ama added Rent', 'USD 1,200.00', $status, $sentAt, $attempts)
            """.trimIndent(),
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
