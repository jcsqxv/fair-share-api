package com.devspace.fairshareapi.groups.controller

import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.groups.domain.GroupInvite
import com.devspace.fairshareapi.groups.domain.InviteCodeDuration
import com.devspace.fairshareapi.groups.repository.GroupInviteRepository
import com.devspace.fairshareapi.notifications.shown
import com.devspace.fairshareapi.shared.countQueries
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import com.jayway.jsonpath.JsonPath
import jakarta.persistence.EntityManagerFactory
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.patch
import org.springframework.test.web.servlet.post
import java.time.Instant
import java.util.UUID

/** Groups that ask an admin to approve each newcomer, and removed members asking to come back. */
class JoinApprovalIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var groupInviteRepository: GroupInviteRepository

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var entityManagerFactory: EntityManagerFactory

    // Ama and Abena are admins; Kofi is a member; Yaw wants to join
    private lateinit var ama: TestUser
    private lateinit var abena: TestUser
    private lateinit var kofi: TestUser
    private lateinit var yaw: TestUser
    private lateinit var group: Group
    private lateinit var invite: GroupInvite

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        abena = createUser("Abena")
        kofi = createUser("Kofi")
        yaw = createUser("Yaw")
        group = createGroup(ama, abena, kofi)
        jdbcTemplate.update("UPDATE group_members SET role = 'ADMIN' WHERE group_id = ? AND user_id = ?", group.id, abena.id)
        invite =
            groupInviteRepository.save(
                GroupInvite(
                    group = group,
                    duration = InviteCodeDuration.ONE_DAY,
                    code = UUID.randomUUID().toString().take(22),
                    expiresAt = Instant.now().plusSeconds(3600),
                    active = true,
                    createdBy = ama.user,
                ),
            )
    }

    @Test
    fun `approval is off until an admin turns it on, and only an admin can`() {
        details(ama).andExpect { jsonPath("$.joinApprovalRequired") { value(false) } }

        setApproval(kofi, true).andExpect { status { isForbidden() } }
        setApproval(ama, true).andExpect {
            status { isOk() }
            jsonPath("$.joinApprovalRequired") { value(true) }
        }
        details(kofi).andExpect { jsonPath("$.joinApprovalRequired") { value(true) } }
        assertThat(
            jdbcTemplate.queryForObject(
                """SELECT "after"->>'joinApprovalRequired' FROM audit_logs WHERE group_id = ? AND action = 'GROUP_UPDATED'""",
                String::class.java,
                group.id,
            ),
        ).isEqualTo("true")
    }

    @Test
    fun `with approval off, a link still joins at once`() {
        join(yaw).andExpect {
            status { isOk() }
            jsonPath("$.id") { value(group.id.toString()) }
        }
        assertThat(status(yaw)).isEqualTo("ACTIVE")
        assertThat(pendingCount()).isZero()
    }

    @Test
    fun `with approval on, a link asks the admins, and using it again asks nothing new`() {
        setApproval(ama, true).andExpect { status { isOk() } }

        val first =
            join(yaw)
                .andExpect {
                    status { isAccepted() }
                    jsonPath("$.groupId") { value(group.id.toString()) }
                    jsonPath("$.groupName") { value(group.name) }
                    jsonPath("$.user.id") { value(yaw.id.toString()) }
                    jsonPath("$.status") { value("PENDING") }
                }.idOf()
        join(yaw).andExpect {
            status { isAccepted() }
            jsonPath("$.id") { value(first) }
        }

        assertThat(status(yaw)).isNull()
        assertThat(pendingCount()).isEqualTo(1)
        assertThat(useCount()).isEqualTo(1)
        // Every active admin hears, in the app and by email; members don't
        assertThat(notified("JOIN_REQUESTED")).containsExactlyInAnyOrder(ama.id, abena.id)
        assertThat(emailed("JOIN_REQUESTED")).containsExactlyInAnyOrder(ama.id, abena.id)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT ${shown("title")} AS title FROM notifications WHERE group_id = ? AND type = 'JOIN_REQUESTED' AND user_id = ?",
                String::class.java,
                group.id,
                ama.id,
            ),
        ).isEqualTo("Yaw asked to join ${group.name}")
        assertThat(audited("JOIN_REQUESTED")).isEqualTo(1)
    }

    @Test
    fun `admins list pending requests, newest first, and members can't`() {
        setApproval(ama, true).andExpect { status { isOk() } }
        val esi = createUser("Esi")
        val older = join(yaw).idOf()
        val newer = join(esi).idOf()

        requests(abena).andExpect {
            status { isOk() }
            jsonPath("$.length()") { value(2) }
            jsonPath("$[0].id") { value(newer) }
            jsonPath("$[0].user.displayName") { value("Esi") }
            jsonPath("$[1].id") { value(older) }
        }
        requests(kofi).andExpect { status { isForbidden() } }
        requests(yaw).andExpect { status { isForbidden() } }
    }

    @Test
    fun `approving makes the person a member, tells them by email and the group in the app`() {
        setApproval(ama, true).andExpect { status { isOk() } }
        val request = join(yaw).idOf()

        decide(abena, request, "approve").andExpect {
            status { isOk() }
            jsonPath("$.status") { value("APPROVED") }
            jsonPath("$.decidedAt") { exists() }
        }

        assertThat(status(yaw)).isEqualTo("ACTIVE")
        assertThat(role(yaw)).isEqualTo("MEMBER")
        assertThat(emailed("JOIN_APPROVED")).containsExactly(yaw.id)
        assertThat(notified("JOIN_APPROVED")).isEmpty()
        assertThat(notified("MEMBER_JOINED")).containsExactlyInAnyOrder(ama.id, kofi.id)
        assertThat(audited("JOIN_REQUEST_APPROVED")).isEqualTo(1)
        assertThat(audited("MEMBER_JOINED")).isEqualTo(1)
        requests(ama).andExpect { jsonPath("$.length()") { value(0) } }
    }

    @Test
    fun `rejecting leaves the person out and tells them by email`() {
        setApproval(ama, true).andExpect { status { isOk() } }
        val request = join(yaw).idOf()

        decide(ama, request, "reject").andExpect {
            status { isOk() }
            jsonPath("$.status") { value("REJECTED") }
        }

        assertThat(status(yaw)).isNull()
        assertThat(emailed("JOIN_REJECTED")).containsExactly(yaw.id)
        assertThat(audited("JOIN_REQUEST_REJECTED")).isEqualTo(1)
        // They may ask again
        join(yaw).andExpect { status { isAccepted() } }
    }

    @Test
    fun `a request that is approved, rejected or withdrawn is read for every admin, and nothing else is`() {
        setApproval(ama, true).andExpect { status { isOk() } }
        val esis = join(createUser("Esi")).idOf()

        // How many queries each takes, with one of them for the notifications
        val decisions =
            mapOf<String, Pair<Long, (String) -> ResultActionsDsl>>(
                "rejected" to (10L to { decide(ama, it, "reject") }),
                "withdrawn" to (8L to { withdraw(yaw, it) }),
                "approved" to (20L to { decide(ama, it, "approve") }),
            )
        decisions.forEach { (name, decision) ->
            val (queries, act) = decision
            val request = join(yaw).idOf()
            assertThat(unreadAbout(request)).`as`(name).containsExactlyInAnyOrder(ama.id, abena.id)

            val count = entityManagerFactory.countQueries { act(request).andExpect { status { isOk() } } }

            assertThat(count).`as`("queries when $name").isEqualTo(queries)
            assertThat(unreadAbout(request)).`as`(name).isEmpty()
        }

        assertThat(unreadAbout(esis)).containsExactlyInAnyOrder(ama.id, abena.id)
        assertThat(unread(abena)).containsExactlyInAnyOrder("JOIN_REQUESTED", "MEMBER_JOINED")
    }

    @Test
    fun `a decided request can't be decided again, and only admins of its group decide`() {
        setApproval(ama, true).andExpect { status { isOk() } }
        val request = join(yaw).idOf()

        decide(kofi, request, "approve").andExpect { status { isForbidden() } }
        decide(ama, request, "reject").andExpect { status { isOk() } }
        decide(ama, request, "approve").andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("INVALID_STATE_TRANSITION") }
        }

        val other = createGroup(ama)
        mockMvc
            .post("/api/v1/groups/${other.id}/join-requests/$request/approve") { header("Authorization", ama.bearer) }
            .andExpect {
                status { isNotFound() }
                jsonPath("$.error.code") { value("JOIN_REQUEST_NOT_FOUND") }
            }
        assertThat(status(yaw)).isNull()
    }

    @Test
    fun `a request can't be approved while the group is archived`() {
        setApproval(ama, true).andExpect { status { isOk() } }
        val request = join(yaw).idOf()
        jdbcTemplate.update("UPDATE groups SET status = 'ARCHIVED' WHERE id = ?", group.id)

        decide(ama, request, "approve").andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("ARCHIVED_GROUP") }
        }
        assertThat(status(yaw)).isNull()
    }

    @Test
    fun `someone removed can only come back through an approved request, even with approval off`() {
        mockMvc
            .delete("/api/v1/groups/${group.id}/members/${kofi.id}") { header("Authorization", ama.bearer) }
            .andExpect { status { isNoContent() } }
        val original = memberRowId(kofi)

        val request = join(kofi).andExpect { status { isAccepted() } }.idOf()
        assertThat(status(kofi)).isEqualTo("REMOVED")

        decide(ama, request, "approve").andExpect { status { isOk() } }
        assertThat(status(kofi)).isEqualTo("ACTIVE")
        // The old membership row comes back
        assertThat(memberRowId(kofi)).isEqualTo(original)
    }

    @Test
    fun `a person has at most one pending request per group`() {
        setApproval(ama, true).andExpect { status { isOk() } }
        join(yaw).andExpect { status { isAccepted() } }

        assertThrows<DataIntegrityViolationException> {
            jdbcTemplate.update(
                "INSERT INTO group_join_requests (id, group_id, user_id, status) VALUES (?, ?, ?, 'PENDING')",
                UUID.randomUUID(),
                group.id,
                yaw.id,
            )
        }
    }

    private fun ResultActionsDsl.idOf(): String = JsonPath.read(andReturn().response.contentAsString, "$.id")

    private fun join(user: TestUser): ResultActionsDsl =
        mockMvc.post("/api/v1/groups/join") {
            header("Authorization", user.bearer)
            contentType = MediaType.APPLICATION_JSON
            content = """{"code":"${invite.code}"}"""
        }

    private fun setApproval(
        caller: TestUser,
        required: Boolean,
    ): ResultActionsDsl =
        mockMvc.patch("/api/v1/groups/${group.id}") {
            header("Authorization", caller.bearer)
            contentType = MediaType.APPLICATION_JSON
            content = """{"joinApprovalRequired": $required}"""
        }

    private fun details(caller: TestUser): ResultActionsDsl =
        mockMvc.get("/api/v1/groups/${group.id}") {
            header("Authorization", caller.bearer)
        }

    private fun requests(caller: TestUser): ResultActionsDsl =
        mockMvc.get("/api/v1/groups/${group.id}/join-requests") { header("Authorization", caller.bearer) }

    private fun decide(
        caller: TestUser,
        requestId: String,
        decision: String,
    ): ResultActionsDsl =
        mockMvc.post("/api/v1/groups/${group.id}/join-requests/$requestId/$decision") { header("Authorization", caller.bearer) }

    private fun withdraw(
        caller: TestUser,
        requestId: String,
    ): ResultActionsDsl = mockMvc.post("/api/v1/account/join-requests/$requestId/cancel") { header("Authorization", caller.bearer) }

    private fun unreadAbout(requestId: String): List<UUID?> =
        jdbcTemplate.queryForList(
            "SELECT user_id FROM notifications WHERE resource_id = ? AND NOT read AND read_at IS NULL",
            UUID::class.java,
            UUID.fromString(requestId),
        )

    private fun unread(user: TestUser): List<String?> =
        jdbcTemplate.queryForList("SELECT type FROM notifications WHERE user_id = ? AND NOT read", String::class.java, user.id)

    private fun status(user: TestUser): String? =
        jdbcTemplate
            .queryForList("SELECT status FROM group_members WHERE group_id = ? AND user_id = ?", String::class.java, group.id, user.id)
            .singleOrNull()

    private fun role(user: TestUser): String? =
        jdbcTemplate.queryForObject(
            "SELECT role FROM group_members WHERE group_id = ? AND user_id = ?",
            String::class.java,
            group.id,
            user.id,
        )

    private fun memberRowId(user: TestUser): UUID? =
        jdbcTemplate.queryForObject("SELECT id FROM group_members WHERE group_id = ? AND user_id = ?", UUID::class.java, group.id, user.id)

    private fun pendingCount(): Int =
        jdbcTemplate.queryForObject(
            "SELECT count(*) FROM group_join_requests WHERE group_id = ? AND status = 'PENDING'",
            Int::class.java,
            group.id,
        )!!

    private fun useCount(): Int = groupInviteRepository.findById(invite.id).orElseThrow().useCount

    private fun notified(type: String): List<UUID?> =
        jdbcTemplate.queryForList("SELECT user_id FROM notifications WHERE group_id = ? AND type = ?", UUID::class.java, group.id, type)

    private fun emailed(type: String): List<UUID?> =
        jdbcTemplate.queryForList(
            "SELECT user_id FROM email_outbox WHERE group_id = ? AND notification_type = ?",
            UUID::class.java,
            group.id,
            type,
        )

    private fun audited(action: String): Int =
        jdbcTemplate.queryForObject(
            "SELECT count(*) FROM audit_logs WHERE group_id = ? AND action = ?",
            Int::class.java,
            group.id,
            action,
        )!!
}
