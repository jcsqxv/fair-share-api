package com.devspace.fairshareapi.audit.repository

import com.devspace.fairshareapi.BaseIntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.core.io.ClassPathResource
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.init.ScriptUtils
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * Flyway applies V11 once at startup, before any test data exists, so this test
 * re-runs the script against rows inserted here. The script is idempotent.
 */
@Transactional
class InviteCodeAuditMigrationTest : BaseIntegrationTest() {
    @Autowired
    lateinit var jdbcTemplate: JdbcTemplate

    @Test
    fun `V11 removes invite codes from existing audit rows and leaves other data alone`() {
        val created =
            insertAuditRow(
                resourceType = "INVITE",
                action = "INVITE_CREATED",
                before = null,
                after = """{"id": "i-1", "code": "live-code-1", "active": true, "useCount": 0}""",
            )
        val deactivated =
            insertAuditRow(
                resourceType = "INVITE",
                action = "INVITE_DEACTIVATED",
                before = """{"id": "i-2", "code": "live-code-2", "active": true}""",
                after = """{"id": "i-2", "code": "live-code-2", "active": false}""",
            )
        val otherResource =
            insertAuditRow(
                resourceType = "GROUP",
                action = "GROUP_UPDATED",
                before = """{"code": "not-an-invite", "name": "Old"}""",
                after = """{"code": "not-an-invite", "name": "New"}""",
            )

        runMigration()

        assertThat(state(created, "before")).isNull()
        assertThat(state(created, "after")).isEqualTo("""{"id": "i-1", "active": true, "useCount": 0}""")
        assertThat(state(deactivated, "before")).isEqualTo("""{"id": "i-2", "active": true}""")
        assertThat(state(deactivated, "after")).isEqualTo("""{"id": "i-2", "active": false}""")
        assertThat(state(otherResource, "before")).isEqualTo("""{"code": "not-an-invite", "name": "Old"}""")
        assertThat(state(otherResource, "after")).isEqualTo("""{"code": "not-an-invite", "name": "New"}""")
    }

    private fun runMigration() {
        jdbcTemplate.execute { connection: java.sql.Connection ->
            ScriptUtils.executeSqlScript(
                connection,
                ClassPathResource("db/migration/V11__remove_invite_codes_from_audit_logs.sql"),
            )
        }
    }

    private fun insertAuditRow(
        resourceType: String,
        action: String,
        before: String?,
        after: String?,
    ): UUID {
        val id = UUID.randomUUID()
        jdbcTemplate.update(
            """
            INSERT INTO audit_logs (id, timestamp, actor_id, group_id, action, resource_type, resource_id, "before", "after")
            VALUES (?, now(), ?, ?, ?, ?, ?, CAST(? AS jsonb), CAST(? AS jsonb))
            """.trimIndent(),
            id,
            UUID.randomUUID(),
            UUID.randomUUID(),
            action,
            resourceType,
            UUID.randomUUID(),
            before,
            after,
        )
        return id
    }

    private fun state(
        id: UUID,
        column: String,
    ): String? = jdbcTemplate.queryForObject("""SELECT "$column"::text FROM audit_logs WHERE id = ?""", String::class.java, id)
}
