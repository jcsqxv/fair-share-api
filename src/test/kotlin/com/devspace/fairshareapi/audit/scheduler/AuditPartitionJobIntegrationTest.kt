package com.devspace.fairshareapi.audit.scheduler

import com.devspace.fairshareapi.BaseIntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Instant
import java.util.UUID

/** The audit log always has partitions for this year and the next two, so audit inserts never fail for lack of one (FS-062). */
class AuditPartitionJobIntegrationTest : BaseIntegrationTest() {
    @Autowired
    private lateinit var job: AuditPartitionJob

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Test
    fun `late in 2030 the job adds 2031 and 2032, and audit rows from 2031 can be written`() {
        val created = job.run(Instant.parse("2030-12-15T10:00:00Z"))

        assertThat(created).isEqualTo(2)
        assertThat(bounds("audit_logs_2031")).isEqualTo("FOR VALUES FROM ('2031-01-01 00:00:00+00') TO ('2032-01-01 00:00:00+00')")
        assertThat(bounds("audit_logs_2032")).isEqualTo("FOR VALUES FROM ('2032-01-01 00:00:00+00') TO ('2033-01-01 00:00:00+00')")
        insertAudit("2031-01-01T00:00:00Z")
        insertAudit("2032-12-31T23:59:59Z")
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM audit_logs_2031", Int::class.java)).isGreaterThanOrEqualTo(1)

        // Running again changes nothing
        assertThat(job.run(Instant.parse("2030-12-20T10:00:00Z"))).isZero()
    }

    @Test
    fun `a year without a partition can't be written, which is what the job prevents`() {
        assertThrows<DataAccessException> { insertAudit("2045-06-01T00:00:00Z") }

        job.run(Instant.parse("2045-01-01T00:00:00Z"))

        insertAudit("2045-06-01T00:00:00Z")
        assertThat(bounds("audit_logs_2047")).isNotNull()
    }

    @Test
    fun `the partitions for this year and the next two exist once the app has started`() {
        val year =
            java.time.ZonedDateTime
                .now(java.time.ZoneOffset.UTC)
                .year
        (year..year + 2).forEach { assertThat(bounds("audit_logs_$it")).`as`("$it").isNotNull() }
    }

    private fun bounds(table: String): String? =
        jdbcTemplate
            .queryForList(
                "SELECT pg_get_expr(c.relpartbound, c.oid) FROM pg_class c WHERE c.relname = ? AND c.relispartition",
                String::class.java,
                table,
            ).singleOrNull()

    private fun insertAudit(at: String) {
        jdbcTemplate.update(
            """
            INSERT INTO audit_logs (id, "timestamp", actor_id, action, resource_type, resource_id)
            VALUES (?, ?::timestamptz, ?, 'GROUP_UPDATED', 'GROUP', ?)
            """.trimIndent(),
            UUID.randomUUID(),
            at,
            UUID.randomUUID(),
            UUID.randomUUID(),
        )
    }
}
