package com.devspace.fairshareapi.settlements.repository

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
import java.time.Duration
import java.time.Instant
import java.util.UUID
import javax.sql.DataSource

/** V43 closes disputes that were followed by another payment. This test migrates a separate schema that is well filled already. */
class SettlementDisputeMigrationTest : BaseIntegrationTest() {
    @Autowired
    private lateinit var dataSource: DataSource

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    private val schema = "v43_migration_test"
    private val ama = UUID.randomUUID()
    private val kofi = UUID.randomUUID()
    private val yaw = UUID.randomUUID()
    private val flat = UUID.randomUUID()
    private val trip = UUID.randomUUID()

    @AfterEach
    fun dropSchema() {
        jdbcTemplate.execute("DROP SCHEMA IF EXISTS $schema CASCADE")
    }

    @Test
    fun `a filled database is migrated quickly, and only disputes followed by another payment are closed`() {
        migrateTo("42")
        addPeople()
        val followed = add("DISPUTED", minute = 1)
        val again = add("DISPUTED", minute = 2)
        add("CANCELLED", minute = 3)
        val otherWay = add("DISPUTED", minute = 1, payer = ama, recipient = kofi)
        val otherPerson = add("DISPUTED", minute = 1, recipient = yaw)
        val otherGroup = add("DISPUTED", minute = 1, group = trip)
        val last = add("DISPUTED", minute = 5, payer = yaw)
        add("CONFIRMED", minute = 4, payer = yaw)
        fill()

        val start = Instant.now()
        migrateTo("43")

        assertThat(Duration.between(start, Instant.now())).isLessThan(Duration.ofSeconds(20))
        inSchema {
            assertThat(
                jdbcTemplate.queryForList(
                    "SELECT id FROM settlements WHERE closed_at IS NOT NULL AND payer_id <> recipient_id",
                    UUID::class.java,
                ),
            ).containsExactlyInAnyOrder(followed, again)
            assertThat(
                jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM settlements WHERE id IN (?, ?, ?, ?) AND status = 'DISPUTED' AND closed_at IS NULL",
                    Int::class.java,
                    otherWay,
                    otherPerson,
                    otherGroup,
                    last,
                ),
            ).isEqualTo(4)
            assertThat(count("closed_at IS NOT NULL AND status <> 'DISPUTED'")).isZero()
            assertThat(count("status = 'DISPUTED' AND payer_id = recipient_id AND closed_at IS NULL")).isLessThanOrEqualTo(1)
        }
        // A reason stays on a payment that goes on, but a disputed one needs one, and only a dispute can be closed
        inSchema { jdbcTemplate.update("UPDATE settlements SET status = 'CONFIRMED' WHERE id = ?", last) }
        listOf("dispute_reason = NULL", "dispute_reason = ' '", "status = 'CONFIRMED', closed_at = now()").forEach {
            assertThrows<DataAccessException>(it) { inSchema { jdbcTemplate.update("UPDATE settlements SET $it WHERE id = ?", otherWay) } }
        }
    }

    private fun count(where: String) = jdbcTemplate.queryForObject("SELECT count(*) FROM settlements WHERE $where", Long::class.java)!!

    private fun add(
        status: String,
        minute: Long,
        payer: UUID = kofi,
        recipient: UUID = ama,
        group: UUID = flat,
    ): UUID {
        val id = UUID.randomUUID()
        inSchema {
            jdbcTemplate.update(
                """
                INSERT INTO settlements (id, group_id, payer_id, recipient_id, amount, status, proof_type, proof_reference, dispute_reason,
                                         created_at, resolved_at)
                VALUES (?, ?, ?, ?, 300, '$status', 'TRANSACTION_REFERENCE', 'MOMO', CASE WHEN '$status' = 'DISPUTED' THEN 'No' END,
                        TIMESTAMPTZ '2026-12-01 10:00Z' + make_interval(mins => $minute), now())
                """.trimIndent(),
                id,
                group,
                payer,
                recipient,
            )
        }
        return id
    }

    /** Very many payments of one pair, the worst case for finding the next one. Told apart by paying themself. */
    private fun fill() {
        inSchema {
            jdbcTemplate.execute("SET LOCAL session_replication_role = replica")
            jdbcTemplate.update(
                """
                INSERT INTO settlements (id, group_id, payer_id, recipient_id, amount, status, proof_type, proof_reference, dispute_reason,
                                         created_at, resolved_at)
                SELECT gen_random_uuid(), ?, ?, ?, 300, CASE WHEN n % 2 = 0 THEN 'DISPUTED' ELSE 'CONFIRMED' END, 'TRANSACTION_REFERENCE',
                       'MOMO', CASE WHEN n % 2 = 0 THEN 'No' END, now() - make_interval(mins => n), now()
                FROM generate_series(1, 200000) n
                """.trimIndent(),
                flat,
                ama,
                ama,
            )
        }
    }

    private fun addPeople() {
        inSchema {
            mapOf(ama to "Ama", kofi to "Kofi", yaw to "Yaw").forEach { (id, name) ->
                jdbcTemplate.update("INSERT INTO users (id, email, display_name) VALUES (?, ?, ?)", id, "$name@example.com", name)
            }
            listOf(flat, trip).forEach {
                jdbcTemplate.update("INSERT INTO groups (id, name, currency, created_by) VALUES (?, 'Flat', 'USD', ?)", it, ama)
            }
        }
    }

    private fun inSchema(changes: () -> Unit) {
        transactionTemplate.executeWithoutResult {
            jdbcTemplate.execute("SET LOCAL search_path TO $schema")
            changes()
        }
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
}
