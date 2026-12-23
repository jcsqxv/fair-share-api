package com.devspace.fairshareapi.settlements.repository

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
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import javax.sql.DataSource

/**
 * V19 makes the database check how a settlement left PENDING (FS-035): every settlement that is no
 * longer pending has a resolution time, a pending one has none, and only a disputed one has a reason.
 * This test migrates a separate schema to V18, stores settlements as before, then applies V19.
 */
class SettlementResolutionMigrationTest : BaseIntegrationTest() {
    @Autowired
    private lateinit var dataSource: DataSource

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    private val schema = "v19_migration_test"
    private val ama = UUID.randomUUID()
    private val kofi = UUID.randomUUID()
    private val group = UUID.randomUUID()

    @AfterEach
    fun dropSchema() {
        jdbcTemplate.execute("DROP SCHEMA IF EXISTS $schema CASCADE")
    }

    @Test
    fun `V19 gives an older settlement that was resolved without a time its creation time`() {
        migrate("18")
        addPeople()
        val created = Instant.parse("2026-11-01T10:00:00Z")
        val confirmed = UUID.randomUUID()
        val pending = UUID.randomUUID()
        inSchema {
            insert("CONFIRMED", resolvedAt = null, id = confirmed, createdAt = created)
            insert("PENDING", resolvedAt = null, id = pending, payer = ama, recipient = kofi)
        }

        migrate("19")

        inSchema {
            assertThat(resolvedAt(confirmed)).isEqualTo(created)
            assertThat(resolvedAt(pending)).isNull()
        }
    }

    @Test
    fun `only a settlement that is no longer pending has a resolution time`() {
        migrate("19")
        addPeople()

        assertThrows<DataAccessException> { inSchema { insert("PENDING", resolvedAt = "now()") } }
        listOf("CONFIRMED", "CANCELLED").forEach { status ->
            assertThrows<DataAccessException>(status) { inSchema { insert(status, resolvedAt = null) } }
        }
        assertDoesNotThrow {
            inSchema {
                insert("PENDING", resolvedAt = null)
                insert("CONFIRMED", resolvedAt = "now()")
                insert("CANCELLED", resolvedAt = "now()")
            }
        }
    }

    @Test
    fun `a disputed settlement has a reason and no other settlement does`() {
        migrate("19")
        addPeople()

        assertThrows<DataAccessException> { inSchema { insert("DISPUTED", resolvedAt = "now()") } }
        assertThrows<DataAccessException> { inSchema { insert("DISPUTED", resolvedAt = "now()", reason = "  ") } }
        assertThrows<DataAccessException> { inSchema { insert("CONFIRMED", resolvedAt = "now()", reason = "Never arrived") } }
        assertDoesNotThrow { inSchema { insert("DISPUTED", resolvedAt = "now()", reason = "Never arrived") } }
    }

    private fun insert(
        status: String,
        resolvedAt: String?,
        reason: String? = null,
        id: UUID = UUID.randomUUID(),
        createdAt: Instant = Instant.now(),
        payer: UUID = kofi,
        recipient: UUID = ama,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO settlements
                (id, group_id, payer_id, recipient_id, amount, status, proof_type, proof_reference, dispute_reason, created_at, resolved_at)
            VALUES (?, ?, ?, ?, 300, '$status', 'TRANSACTION_REFERENCE', 'MOMO-123', ?, ?, ${resolvedAt ?: "NULL"})
            """.trimIndent(),
            id,
            group,
            payer,
            recipient,
            reason,
            Timestamp.from(createdAt),
        )
    }

    private fun resolvedAt(id: UUID): Instant? =
        jdbcTemplate.queryForObject("SELECT resolved_at FROM settlements WHERE id = ?", Timestamp::class.java, id)?.toInstant()

    private fun inSchema(changes: () -> Unit) {
        transactionTemplate.executeWithoutResult {
            jdbcTemplate.execute("SET LOCAL search_path TO $schema")
            changes()
        }
    }

    private fun addPeople() {
        inSchema {
            jdbcTemplate.update("INSERT INTO users (id, email, display_name) VALUES (?, 'ama@example.com', 'Ama')", ama)
            jdbcTemplate.update("INSERT INTO users (id, email, display_name) VALUES (?, 'kofi@example.com', 'Kofi')", kofi)
            jdbcTemplate.update("INSERT INTO groups (id, name, currency, created_by) VALUES (?, 'Flat', 'USD', ?)", group, ama)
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
