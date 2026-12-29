package com.devspace.fairshareapi.audit.controller

import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import com.jayway.jsonpath.JsonPath
import jakarta.persistence.EntityManagerFactory
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.hibernate.SessionFactory
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import java.sql.Timestamp
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

/** Active members read their group's history; what only admins may see is neither shown to others nor counted. */
class AuditLogControllerIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var entityManagerFactory: EntityManagerFactory

    // Ama is the admin; Kofi is a member
    private lateinit var ama: TestUser
    private lateinit var kofi: TestUser
    private lateinit var outsider: TestUser
    private lateinit var group: Group

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        kofi = createUser("Kofi")
        outsider = createUser("Outsider")
        group = createGroup(ama, kofi)
    }

    @Test
    fun `an admin reads the group's entries newest first, with the actor and both snapshots`() {
        val older = entry(group, kofi, "EXPENSE_CREATED", "EXPENSE", minutesAgo = 10, after = """{"title": "Rent"}""")
        val newer =
            entry(
                group,
                ama,
                "EXPENSE_UPDATED",
                "EXPENSE",
                minutesAgo = 1,
                before = """{"title": "Rent"}""",
                after = """{"title": "Rent and water"}""",
            )

        logs(ama).andExpect {
            status { isOk() }
            jsonPath("$.content.length()") { value(2) }
            jsonPath("$.content[0].id") { value(newer.toString()) }
            jsonPath("$.content[0].action") { value("EXPENSE_UPDATED") }
            jsonPath("$.content[0].resourceType") { value("EXPENSE") }
            jsonPath("$.content[0].resourceId") { exists() }
            jsonPath("$.content[0].timestamp") { exists() }
            jsonPath("$.content[0].actor.id") { value(ama.id.toString()) }
            jsonPath("$.content[0].actor.displayName") { value("Ama") }
            jsonPath("$.content[0].before.title") { value("Rent") }
            jsonPath("$.content[0].after.title") { value("Rent and water") }
            jsonPath("$.content[1].id") { value(older.toString()) }
            jsonPath("$.content[1].actor.displayName") { value("Kofi") }
            jsonPath("$.content[1].before") { value(null) }
            jsonPath("$.page.totalElements") { value(2) }
        }
    }

    @Test
    fun `the IP address is never returned`() {
        entry(group, ama, "GROUP_UPDATED", "GROUP", minutesAgo = 1)

        logs(ama).andExpect {
            status { isOk() }
            jsonPath("$.content[0].ipAddress") { doesNotExist() }
            content { string(not(containsString("203.0.113.7"))) }
        }
    }

    @Test
    fun `entries from another group never show up`() {
        val other = createGroup(ama, kofi)
        entry(other, ama, "GROUP_UPDATED", "GROUP", minutesAgo = 1)
        val mine = entry(group, ama, "GROUP_UPDATED", "GROUP", minutesAgo = 2)

        logs(ama).andExpect {
            jsonPath("$.content.length()") { value(1) }
            jsonPath("$.content[0].id") { value(mine.toString()) }
        }
    }

    @Test
    fun `filtering by INVITE shows a deactivation after its creation, newest first`() {
        entry(group, ama, "EXPENSE_CREATED", "EXPENSE", minutesAgo = 5)
        invite(ama, "activate").andExpect { status { isOk() } }
        invite(ama, "deactivate").andExpect { status { isOk() } }

        logs(ama, "?resourceType=INVITE").andExpect {
            status { isOk() }
            jsonPath("$.content.length()") { value(2) }
            jsonPath("$.content[0].action") { value("INVITE_DEACTIVATED") }
            jsonPath("$.content[1].action") { value("INVITE_CREATED") }
            jsonPath("$.content[1].after.duration") { value("ONE_DAY") }
            jsonPath("$.content[1].actor.id") { value(ama.id.toString()) }
        }
        logs(ama, "?resourceType=NOPE").andExpect { status { isBadRequest() } }
    }

    @Test
    fun `the log can be limited to what one person did, together with the resource type`() {
        entry(group, ama, "EXPENSE_CREATED", "EXPENSE", minutesAgo = 3)
        val edited = entry(group, kofi, "EXPENSE_UPDATED", "EXPENSE", minutesAgo = 2)
        val invited = entry(group, kofi, "INVITE_CREATED", "INVITE", minutesAgo = 1)

        logs(ama, "?actorId=${kofi.id}").andExpect {
            jsonPath("$.page.totalElements") { value(2) }
            jsonPath("$.content[0].id") { value(invited.toString()) }
            jsonPath("$.content[1].id") { value(edited.toString()) }
        }
        logs(ama, "?actorId=${kofi.id}&resourceType=EXPENSE").andExpect {
            jsonPath("$.content.length()") { value(1) }
            jsonPath("$.content[0].id") { value(edited.toString()) }
        }
        logs(ama, "?actorId=${outsider.id}").andExpect { jsonPath("$.page.totalElements") { value(0) } }
        logs(ama, "?actorId=nope").andExpect { status { isBadRequest() } }
    }

    @Test
    fun `people outside the group are refused, also once they have left`() {
        entry(group, ama, "GROUP_UPDATED", "GROUP", minutesAgo = 1)

        logs(outsider).andExpect { status { isForbidden() } }
        listOf(ama, kofi).forEach {
            logs(it).andExpect { status { isOk() } }
            jdbcTemplate.update(
                "UPDATE group_members SET status = 'LEFT', left_at = joined_at WHERE group_id = ? AND user_id = ?",
                group.id,
                it.id,
            )
            logs(it).andExpect { status { isForbidden() } }
        }
        mockMvc.get("/api/v1/groups/${group.id}/audit-logs").andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `a member sees everything but invite links and requests to join, in every filter, search and count`() {
        val shown =
            listOf("EXPENSE", "RECURRING_EXPENSE", "SETTLEMENT", "GROUP", "MEMBER").mapIndexed { i, type ->
                entry(group, ama, "GROUP_UPDATED", type, minutesAgo = i + 1L, after = """{"title": "Secret"}""")
            }
        val hidden =
            listOf("INVITE" to "INVITE_CREATED", "JOIN_REQUEST" to "JOIN_REQUESTED").map { (type, action) ->
                entry(group, outsider, action, type, minutesAgo = 10, after = """{"title": "Secret"}""")
            }

        listOf("", "?actorId=${ama.id}", "?q=secret", "?q=ama").forEach {
            assertThat(idsIn(logs(kofi, it))).`as`(it).isEqualTo(shown.map(UUID::toString))
            logs(kofi, "$it${if (it.isEmpty()) "?" else "&"}size=1").andExpect { jsonPath("$.page.totalElements") { value(5) } }
        }
        listOf("?resourceType=INVITE", "?resourceType=JOIN_REQUEST", "?actorId=${outsider.id}", "?q=outsider").forEach {
            logs(kofi, it).andExpect {
                status { isOk() }
                jsonPath("$.page.totalElements") { value(0) }
            }
        }
        assertThat(idsIn(logs(ama))).containsAll((shown + hidden).map(UUID::toString)).hasSize(7)
        logs(ama, "?q=outsider").andExpect { jsonPath("$.page.totalElements") { value(2) } }
    }

    @Test
    fun `a member isn't told that an admin let someone in`() {
        val joined = entry(group, ama, "MEMBER_JOINED", "MEMBER", minutesAgo = 1, after = """{"userId": "${outsider.id}"}""")

        logs(kofi).andExpect { jsonPath("$.content[0].actor.displayName") { value("Outsider") } }
        assertThat(idsIn(logs(kofi, "?actorId=${outsider.id}"))).containsExactly(joined.toString())
        assertThat(idsIn(logs(kofi, "?q=outsider"))).containsExactly(joined.toString())
        listOf("?actorId=${ama.id}", "?q=ama").forEach { assertThat(idsIn(logs(kofi, it))).`as`(it).isEmpty() }

        logs(ama).andExpect { jsonPath("$.content[0].actor.displayName") { value("Ama") } }
        assertThat(idsIn(logs(ama, "?actorId=${ama.id}"))).containsExactly(joined.toString())
        assertThat(idsIn(logs(ama, "?actorId=${outsider.id}"))).isEmpty()
    }

    private fun idsIn(result: ResultActionsDsl): List<String> =
        JsonPath.read(
            result
                .andExpect { status { isOk() } }
                .andReturn()
                .response.contentAsString,
            "$.content[*].id",
        )

    @Test
    fun `the log is paged, at most 100 to a page, and sorts only by timestamp`() {
        (1..3).forEach { entry(group, ama, "GROUP_UPDATED", "GROUP", minutesAgo = it.toLong()) }
        val oldest = entry(group, ama, "GROUP_CREATED", "GROUP", minutesAgo = 60)

        logs(ama, "?size=2").andExpect {
            jsonPath("$.content.length()") { value(2) }
            jsonPath("$.page.size") { value(2) }
            jsonPath("$.page.totalElements") { value(4) }
        }
        logs(ama).andExpect { jsonPath("$.page.size") { value(20) } }
        logs(ama, "?size=500").andExpect { jsonPath("$.page.size") { value(100) } }
        logs(ama, "?sort=timestamp,asc").andExpect {
            status { isOk() }
            jsonPath("$.content[0].id") { value(oldest.toString()) }
        }
        logs(ama, "?sort=action").andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("INVALID_SORT") }
        }
    }

    @Test
    fun `an entry whose actor no longer exists still shows, with a placeholder`() {
        val gone = UUID.randomUUID()
        entry(group, null, "MEMBER_LEFT", "MEMBER", minutesAgo = 1, actorId = gone)

        logs(ama).andExpect {
            status { isOk() }
            jsonPath("$.content[0].actor.id") { value(gone.toString()) }
            jsonPath("$.content[0].actor.displayName") { value("Deleted user") }
        }
    }

    @Test
    fun `actors are loaded in one query however many there are`() {
        entry(group, ama, "GROUP_UPDATED", "GROUP", minutesAgo = 1)
        val few = queriesToRead()

        val others = (1..5).map { createUser("Member$it") }
        others.forEachIndexed { i, it -> entry(group, it, "MEMBER_JOINED", "MEMBER", minutesAgo = 2L + i) }
        assertThat(queriesToRead()).isEqualTo(few)
    }

    private fun queriesToRead(): Long {
        // Once first, so a one-off lookup on the first request isn't counted
        logs(ama, "?size=100").andExpect { status { isOk() } }
        val statistics = entityManagerFactory.unwrap(SessionFactory::class.java).statistics
        statistics.isStatisticsEnabled = true
        statistics.clear()
        try {
            logs(ama, "?size=100").andExpect { status { isOk() } }
            return statistics.prepareStatementCount
        } finally {
            statistics.isStatisticsEnabled = false
        }
    }

    private fun entry(
        inGroup: Group,
        actor: TestUser?,
        action: String,
        resourceType: String,
        minutesAgo: Long,
        before: String? = null,
        after: String? = null,
        actorId: UUID? = actor?.id,
    ): UUID {
        val id = UUID.randomUUID()
        val at = Instant.now().truncatedTo(ChronoUnit.MILLIS).minus(minutesAgo, ChronoUnit.MINUTES)
        jdbcTemplate.update(
            """
            INSERT INTO audit_logs (id, "timestamp", actor_id, group_id, action, resource_type, resource_id, before, after, ip_address)
            VALUES (?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), CAST(? AS jsonb), '203.0.113.7')
            """.trimIndent(),
            id,
            Timestamp.from(at),
            actorId,
            inGroup.id,
            action,
            resourceType,
            UUID.randomUUID(),
            before,
            after,
        )
        return id
    }

    private fun invite(
        caller: TestUser,
        change: String,
    ): ResultActionsDsl =
        mockMvc.post("/api/v1/groups/${group.id}/invites/$change") {
            header("Authorization", caller.bearer)
            contentType = MediaType.APPLICATION_JSON
            content = """{"duration": "ONE_DAY"}"""
        }

    private fun logs(
        caller: TestUser,
        query: String = "",
    ): ResultActionsDsl = mockMvc.get("/api/v1/groups/${group.id}/audit-logs$query") { header("Authorization", caller.bearer) }
}
