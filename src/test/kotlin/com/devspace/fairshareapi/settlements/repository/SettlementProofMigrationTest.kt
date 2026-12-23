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
import java.util.UUID
import javax.sql.DataSource

/**
 * V18 stores a settlement's photo as a storage key (FS-033), and makes the database check that each
 * settlement has exactly the proof its type says, and that two people have at most one pending
 * settlement in a group. This test migrates a separate schema to V17, stores a settlement as before, then
 * applies V18.
 */
class SettlementProofMigrationTest : BaseIntegrationTest() {
    @Autowired
    private lateinit var dataSource: DataSource

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    private val schema = "v18_migration_test"
    private val ama = UUID.randomUUID()
    private val kofi = UUID.randomUUID()
    private val group = UUID.randomUUID()

    @AfterEach
    fun dropSchema() {
        jdbcTemplate.execute("DROP SCHEMA IF EXISTS $schema CASCADE")
    }

    @Test
    fun `V18 keeps a stored photo as the settlement's proof key`() {
        migrate("17")
        addPeople()
        val id = UUID.randomUUID()
        inSchema {
            jdbcTemplate.update(
                """
                INSERT INTO settlements (id, group_id, payer_id, recipient_id, amount, status, proof_type, proof_image_url)
                VALUES (?, ?, ?, ?, 300, 'CONFIRMED', 'IMAGE', 'settlement-proofs/a.jpg')
                """.trimIndent(),
                id,
                group,
                kofi,
                ama,
            )
        }

        migrate("18")

        inSchema {
            assertThat(jdbcTemplate.queryForObject("SELECT proof_key FROM settlements WHERE id = ?", String::class.java, id))
                .isEqualTo("settlement-proofs/a.jpg")
        }
    }

    @Test
    fun `a settlement must carry exactly the proof its type says`() {
        migrate("18")
        addPeople()

        listOf(
            "'IMAGE', NULL, NULL",
            "'IMAGE', 'settlement-proofs/a.jpg', 'MOMO-123'",
            "'TRANSACTION_REFERENCE', NULL, NULL",
            "'TRANSACTION_REFERENCE', 'settlement-proofs/a.jpg', 'MOMO-123'",
        ).forEach { proof ->
            assertThrows<DataAccessException>(proof) { inSchema { insert("CONFIRMED", proof) } }
        }
        assertDoesNotThrow {
            inSchema {
                insert("CONFIRMED", "'IMAGE', 'settlement-proofs/a.jpg', NULL")
                insert("CONFIRMED", "'TRANSACTION_REFERENCE', NULL, 'MOMO-123'")
            }
        }
    }

    @Test
    fun `two people have at most one pending settlement in a group`() {
        migrate("18")
        addPeople()
        inSchema {
            insert("PENDING", REFERENCE)
            insert("CANCELLED", REFERENCE)
            insert("CONFIRMED", REFERENCE)
        }

        assertThrows<DataAccessException> { inSchema { insert("PENDING", REFERENCE) } }
        // The other direction is a different pair
        assertDoesNotThrow { inSchema { insert("PENDING", REFERENCE, payer = ama, recipient = kofi) } }
    }

    private fun insert(
        status: String,
        proof: String,
        payer: UUID = kofi,
        recipient: UUID = ama,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO settlements (id, group_id, payer_id, recipient_id, amount, status, proof_type, proof_key, proof_reference)
            VALUES (?, ?, ?, ?, 300, '$status', $proof)
            """.trimIndent(),
            UUID.randomUUID(),
            group,
            payer,
            recipient,
        )
    }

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

    private companion object {
        const val REFERENCE = "'TRANSACTION_REFERENCE', NULL, 'MOMO-123'"
    }
}
