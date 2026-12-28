package com.devspace.fairshareapi.audit.scheduler

import com.devspace.fairshareapi.BaseIntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import java.sql.Timestamp
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** Entries of the audit log lose their IP address after 90 days, and nothing else. */
class AuditIpAddressJobIntegrationTest : BaseIntegrationTest() {
    @Autowired
    private lateinit var job: AuditIpAddressJob

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    private val now: Instant = Instant.parse("2027-02-15T03:30:00Z")

    @BeforeEach
    fun onlyThisTestsAddresses() {
        jdbcTemplate.update("UPDATE audit_logs SET ip_address = NULL")
    }

    @Test
    fun `an entry of 91 days loses its address, one of 89 days keeps it, and nothing else changes`() {
        val old = insert(days = 91)
        val recent = insert(days = 89)
        val before = listOf(old, recent).map(::entry)

        assertThat(job.run(now)).isEqualTo(1)

        val after = listOf(old, recent).map(::entry)
        assertThat(after[0]["ip_address"]).isNull()
        assertThat(after[0] - "ip_address").isEqualTo(before[0] - "ip_address")
        assertThat(after[1]).isEqualTo(before[1])
        assertThat(job.run(now)).isZero()
    }

    @Test
    fun `many old addresses go in batches, each in its own transaction, also from last year's partition`() {
        val entries = (91L..97L).map { insert(days = it) }

        assertThat(job.run(now, batchSize = 3)).isEqualTo(7)

        assertThat(entries.map { entry(it)["ip_address"] }).containsOnlyNulls()
        // Postgres keeps the transaction that last wrote each row
        val transactions =
            entries.map {
                jdbcTemplate.queryForObject(
                    "SELECT xmin::text FROM audit_logs WHERE id = ?",
                    String::class.java,
                    it,
                )
            }
        assertThat(transactions.distinct()).hasSize(3)
    }

    @Test
    fun `the number of days must be at least 1, so a wrong setting can't remove every address`() {
        assertThrows<IllegalArgumentException> { AuditIpAddressJob(jdbcTemplate, days = 0) }
    }

    private fun insert(days: Long): UUID {
        val id = UUID.randomUUID()
        jdbcTemplate.update(
            """
            INSERT INTO audit_logs (id, "timestamp", actor_id, group_id, action, resource_type, resource_id, "before", "after", ip_address)
            VALUES (?, ?, ?, ?, 'GROUP_UPDATED', 'GROUP', ?, '{"name": "Old"}'::jsonb, '{"name": "New"}'::jsonb, '203.0.113.7')
            """.trimIndent(),
            id,
            Timestamp.from(now.minus(Duration.ofDays(days))),
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
        )
        return id
    }

    private fun entry(id: UUID): Map<String, Any?> =
        jdbcTemplate.queryForMap("SELECT *, \"before\"::text AS b, \"after\"::text AS a FROM audit_logs WHERE id = ?", id)
}
