package com.devspace.fairshareapi.shared

import com.devspace.fairshareapi.BaseIntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate
import java.util.UUID
import javax.sql.DataSource

/** V46 drops indexes. This test migrates a separate schema that has rows in the tables they were on. */
class UnusedIndexMigrationTest : BaseIntegrationTest() {
    @Autowired
    private lateinit var dataSource: DataSource

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    private val schema = "v46_migration_test"

    private val ama = UUID.randomUUID()
    private val kofi = UUID.randomUUID()
    private val group = UUID.randomUUID()

    @AfterEach
    fun dropSchema() {
        jdbcTemplate.execute("DROP SCHEMA IF EXISTS $schema CASCADE")
    }

    @Test
    fun `the unused indexes go, also in every partition, and one pending payment per pair still holds`() {
        migrateTo("45")
        inSchema { fill() }
        assertThat(indexes()).containsAll(DROPPED)
        val partitionIndexes = auditIndexes()

        migrateTo("46")

        assertThat(indexes()).doesNotContainAnyElementsOf(DROPPED).contains("uq_settlements_pending_pair")
        // Two of each partition's indexes were the ones on the values
        assertThat(auditIndexes()).isEqualTo(partitionIndexes - 2 * partitions())
        assertThat(count("audit_logs")).isEqualTo(1)
        assertThrows<DuplicateKeyException> { inSchema { addPendingPayment() } }
    }

    private fun fill() {
        listOf(ama to "ama", kofi to "kofi").forEach { (id, name) ->
            jdbcTemplate.update("INSERT INTO users (id, email, display_name) VALUES (?, ?, ?)", id, "$name@example.com", name)
        }
        jdbcTemplate.update("INSERT INTO groups (id, name, currency, created_by) VALUES (?, 'Flat 4', 'USD', ?)", group, ama)
        jdbcTemplate.update(
            """
            INSERT INTO audit_logs (id, group_id, actor_id, action, resource_id, resource_type, after)
            VALUES (gen_random_uuid(), ?, ?, 'GROUP_CREATED', ?, 'GROUP', '{"name": "Flat 4"}')
            """.trimIndent(),
            group,
            ama,
            group,
        )
        addPendingPayment()
    }

    private fun addPendingPayment() {
        jdbcTemplate.update(
            """
            INSERT INTO settlements (id, group_id, payer_id, recipient_id, amount, status, proof_type, proof_reference, settled_at)
            VALUES (gen_random_uuid(), ?, ?, ?, 500, 'PENDING', 'TRANSACTION_REFERENCE', 'ref', CURRENT_DATE)
            """.trimIndent(),
            group,
            kofi,
            ama,
        )
    }

    private fun inSchema(work: () -> Unit) =
        transactionTemplate.executeWithoutResult {
            jdbcTemplate.execute("SET LOCAL search_path TO $schema")
            work()
        }

    private fun indexes(): List<String> =
        jdbcTemplate.queryForList("SELECT indexname FROM pg_indexes WHERE schemaname = ?", String::class.java, schema).filterNotNull()

    private fun auditIndexes(): Int =
        jdbcTemplate.queryForObject(
            "SELECT count(*) FROM pg_indexes WHERE schemaname = ? AND tablename LIKE 'audit\\_logs\\_%'",
            Int::class.java,
            schema,
        )!!

    private fun partitions(): Int =
        jdbcTemplate.queryForObject(
            "SELECT count(*) FROM pg_inherits WHERE inhparent = '$schema.audit_logs'::regclass",
            Int::class.java,
        )!!

    private fun count(table: String): Int = jdbcTemplate.queryForObject("SELECT count(*) FROM $schema.$table", Int::class.java)!!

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

    private companion object {
        val DROPPED =
            listOf(
                "idx_audit_logs_before_gin",
                "idx_audit_logs_after_gin",
                "uq_settlement_pending",
                "idx_group_invites_code_active",
                "idx_expense_photos_expense_id",
                "idx_settlements_status",
                "idx_expenses_expense_date",
            )
    }
}
