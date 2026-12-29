package com.devspace.fairshareapi.groups.controller

import com.devspace.fairshareapi.currencies.service.ExchangeRateService
import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.groups.domain.GroupInvite
import com.devspace.fairshareapi.groups.domain.GroupStatus
import com.devspace.fairshareapi.groups.domain.InviteCodeDuration
import com.devspace.fairshareapi.groups.domain.MemberStatus
import com.devspace.fairshareapi.groups.repository.GroupInviteRepository
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import java.sql.Connection
import java.sql.DriverManager
import java.time.Instant
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** At most 30 active members in a group and 50 groups per person, however many ask at once. */
class GroupLimitsIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var groupInviteRepository: GroupInviteRepository

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    // Creating a group asks whether its currency is supported
    @MockitoBean
    private lateinit var exchangeRateService: ExchangeRateService

    private val executor = Executors.newFixedThreadPool(2)

    @AfterEach
    fun tearDown() {
        executor.shutdownNow()
    }

    @Test
    fun `a full group refuses a newcomer, and its link says so`() {
        val admin = createUser("Ama")
        val group = groupWithMembers(admin, 29)
        val code = invite(group, admin)
        val yaw = createUser("Yaw")

        preview(yaw, code).andExpect { jsonPath("$.groupFull") { value(false) } }
        join(yaw, code).andExpect { status { isOk() } }
        preview(createUser("Esi"), code).andExpect { jsonPath("$.groupFull") { value(true) } }

        join(createUser("Esi"), code).andExpectRefused("GROUP_FULL", "This group is full. A group can have up to 30 people.")
    }

    @Test
    fun `asking to join a full group is refused, and nothing waits`() {
        val admin = createUser("Ama")
        val group = groupWithMembers(admin, 30, approval = true)
        val yaw = createUser("Yaw")

        join(yaw, invite(group, admin)).andExpectRefused("GROUP_FULL", "This group is full. A group can have up to 30 people.")

        assertThat(pendingRequests(group)).isZero()
    }

    @Test
    fun `a request waits while the group fills up, and is approved once there is room`() {
        val admin = createUser("Ama")
        val group = groupWithMembers(admin, 29, approval = true)
        val code = invite(group, admin)
        val jude = createUser("Jude")
        val request = ask(jude, code)
        addMember(group, createUser("Kofi"))

        approve(admin, group, request)
            .andExpectRefused("APPROVAL_GROUP_FULL", "The group is full. Someone has to leave before Jude can join.")
        // Using the link again still finds the request
        join(jude, code).andExpect { status { isAccepted() } }
        assertThat(pendingRequests(group)).isOne()

        removeOne(group, admin)
        approve(admin, group, request).andExpect { status { isOk() } }
        assertThat(activeMembers(group)).isEqualTo(30)
    }

    @Test
    fun `a group above the limit keeps everyone, and nobody comes back into a full one`() {
        val admin = createUser("Ama")
        val group = groupWithMembers(admin, 32)
        val code = invite(group, admin)
        val left = createUser("Esi")
        addMember(group, left)
        setStatus(group, left, MemberStatus.LEFT)

        join(left, code).andExpect { jsonPath("$.error.code") { value("GROUP_FULL") } }

        assertThat(activeMembers(group)).isEqualTo(32)
        mockMvc.get("/api/v1/groups/${group.id}") { header("Authorization", admin.bearer) }.andExpect { status { isOk() } }
    }

    @Test
    fun `someone removed can't ask to come back into a full group`() {
        val admin = createUser("Ama")
        val group = groupWithMembers(admin, 30)
        val removed = createUser("Esi")
        addMember(group, removed)
        setStatus(group, removed, MemberStatus.REMOVED)

        join(removed, invite(group, admin)).andExpect { jsonPath("$.error.code") { value("GROUP_FULL") } }
    }

    @Test
    fun `someone in 50 groups can't create or join another`() {
        val yaw = createUser("Yaw")
        repeat(50) { createGroup(yaw) }
        val admin = createUser("Ama")
        val message = "You're in 50 groups, which is the most. Leave or archive one first."

        create(yaw).andExpectRefused("GROUP_LIMIT_REACHED", message)
        join(yaw, invite(createGroup(admin), admin)).andExpectRefused("GROUP_LIMIT_REACHED", message)
        val asked = createGroup(admin).apply { joinApprovalRequired = true }.let { groupRepository.save(it) }
        join(yaw, invite(asked, admin)).andExpectRefused("GROUP_LIMIT_REACHED", message)
        assertThat(pendingRequests(asked)).isZero()
    }

    @Test
    fun `someone who is nowhere an admin is only told to leave one`() {
        val admin = createUser("Ama")
        val yaw = createUser("Yaw")
        repeat(50) { createGroup(admin, yaw) }

        create(yaw).andExpectRefused("GROUP_LIMIT_REACHED", "You're in 50 groups, which is the most. Leave one first.")
    }

    @Test
    fun `archived groups don't count, and can always be brought back`() {
        val yaw = createUser("Yaw")
        val groups = (1..50).map { createGroup(yaw) }
        mockMvc.post("/api/v1/groups/${groups[0].id}/archive") { header("Authorization", yaw.bearer) }.andExpect {
            status { isNoContent() }
        }

        create(yaw).andExpect { status { isCreated() } }
        mockMvc.post("/api/v1/groups/${groups[0].id}/reactivate") { header("Authorization", yaw.bearer) }.andExpect {
            status { isNoContent() }
        }
        assertThat(groupRepository.findStatusById(groups[0].id)).isEqualTo(GroupStatus.ACTIVE)
        create(yaw).andExpect { jsonPath("$.error.code") { value("GROUP_LIMIT_REACHED") } }
    }

    @Test
    fun `approving someone in 50 groups is refused without saying why`() {
        val admin = createUser("Ama")
        val group = groupWithMembers(admin, 1, approval = true)
        val jude = createUser("Jude")
        val request = ask(jude, invite(group, admin))
        repeat(50) { createGroup(jude) }

        approve(admin, group, request).andExpectRefused("MEMBER_GROUP_LIMIT_REACHED", "Jude can't join another group right now.")

        assertThat(pendingRequests(group)).isOne()
        assertThat(activeMembers(group)).isOne()
    }

    @Test
    fun `two joining at once can't both take the last place`() {
        val admin = createUser("Ama")
        val group = groupWithMembers(admin, 29)
        val code = invite(group, admin)
        val (yaw, esi) = createUser("Yaw") to createUser("Esi")

        val answers = atOnce("groups", group.id, { join(yaw, code) }, { join(esi, code) })

        assertThat(answers).containsExactlyInAnyOrder(200, 409)
        assertThat(activeMembers(group)).isEqualTo(30)
    }

    @Test
    fun `an approval and a join at once can't both take the last place`() {
        val admin = createUser("Ama")
        val group = groupWithMembers(admin, 29, approval = true)
        val request = ask(createUser("Jude"), invite(group, admin))
        // Someone who left comes straight back, without approval, once it is off again
        val kofi = createUser("Kofi")
        addMember(group, kofi)
        setStatus(group, kofi, MemberStatus.LEFT)
        jdbcTemplate.update("UPDATE groups SET join_approval_required = false WHERE id = ?", group.id)
        val code = invite(group, admin, InviteCodeDuration.SEVEN_DAYS)

        val answers = atOnce("groups", group.id, { approve(admin, group, request) }, { join(kofi, code) })

        assertThat(answers).containsExactlyInAnyOrder(200, 409)
        assertThat(activeMembers(group)).isEqualTo(30)
    }

    @Test
    fun `two groups created at once can't both be the 50th`() {
        val yaw = createUser("Yaw")
        repeat(49) { createGroup(yaw) }

        val answers = atOnce("users", yaw.id, { create(yaw) }, { create(yaw) })

        assertThat(answers).containsExactlyInAnyOrder(201, 409)
    }

    @Test
    fun `an approval and a join of the same person at once can't get them past 50`() {
        val admin = createUser("Ama")
        val asked = groupWithMembers(admin, 1, approval = true)
        val jude = createUser("Jude")
        val request = ask(jude, invite(asked, admin))
        repeat(49) { createGroup(jude) }
        val open = createGroup(admin)
        val code = invite(open, admin)

        val answers = atOnce("users", jude.id, { approve(admin, asked, request) }, { join(jude, code) })

        assertThat(answers.filter { it == 200 }).hasSize(1)
        assertThat(answers.filter { it == 409 }).hasSize(1)
    }

    /**
     * Holds the row [id] of [table] on a connection of its own, so that both requests are under way before either
     * can finish, then lets them go. Returns their statuses.
     */
    private fun atOnce(
        table: String,
        id: UUID,
        first: () -> ResultActionsDsl,
        second: () -> ResultActionsDsl,
    ): List<Int> =
        ownConnection().use { connection ->
            connection.autoCommit = false
            connection.prepareStatement("SELECT id FROM $table WHERE id = ? FOR NO KEY UPDATE").use {
                it.setObject(1, id)
                it.executeQuery()
            }
            val responses = listOf(first, second).map { request -> executor.submit<ResultActionsDsl> { request() } }
            Thread.sleep(500)
            assertThat(responses.map { it.isDone }).`as`("both wait for the lock").containsOnly(false)
            connection.commit()
            responses.map {
                it
                    .get(20, TimeUnit.SECONDS)
                    .andReturn()
                    .response.status
            }
        }

    // Not from the application's pool, which the two requests fill
    private fun ownConnection(): Connection =
        DriverManager.getConnection(postgresContainer.jdbcUrl, postgresContainer.username, postgresContainer.password)

    private fun groupWithMembers(
        admin: TestUser,
        count: Int,
        approval: Boolean = false,
    ): Group {
        val group = createGroup(admin, *Array(count - 1) { createUser("Member") })
        group.joinApprovalRequired = approval
        return groupRepository.save(group)
    }

    private fun addMember(
        group: Group,
        user: TestUser,
    ) {
        jdbcTemplate.update(
            "INSERT INTO group_members (id, group_id, user_id, role, status) VALUES (?, ?, ?, 'MEMBER', 'ACTIVE')",
            UUID.randomUUID(),
            group.id,
            user.id,
        )
    }

    private fun setStatus(
        group: Group,
        user: TestUser,
        status: MemberStatus,
    ) {
        jdbcTemplate.update(
            "UPDATE group_members SET status = ?, left_at = GREATEST(now(), joined_at) WHERE group_id = ? AND user_id = ?",
            status.name,
            group.id,
            user.id,
        )
    }

    private fun removeOne(
        group: Group,
        admin: TestUser,
    ) {
        jdbcTemplate.update(
            "UPDATE group_members SET status = 'LEFT', left_at = GREATEST(now(), joined_at) WHERE id = " +
                "(SELECT id FROM group_members WHERE group_id = ? AND user_id <> ? AND status = 'ACTIVE' LIMIT 1)",
            group.id,
            admin.id,
        )
    }

    private fun activeMembers(group: Group): Int = groupMemberRepository.countByGroupIdAndStatus(group.id, MemberStatus.ACTIVE)

    private fun pendingRequests(group: Group): Int =
        jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM group_join_requests WHERE group_id = ? AND status = 'PENDING'",
            Int::class.java,
            group.id,
        )!!

    private fun invite(
        group: Group,
        admin: TestUser,
        duration: InviteCodeDuration = InviteCodeDuration.ONE_DAY,
    ): String =
        groupInviteRepository
            .save(
                GroupInvite(
                    group = group,
                    duration = duration,
                    code = UUID.randomUUID().toString().take(22),
                    expiresAt = Instant.now().plusSeconds(3600),
                    active = true,
                    createdBy = admin.user,
                ),
            ).code

    private fun preview(
        user: TestUser,
        code: String,
    ): ResultActionsDsl = mockMvc.get("/api/v1/invites/$code") { header("Authorization", user.bearer) }

    private fun join(
        user: TestUser,
        code: String,
    ): ResultActionsDsl =
        mockMvc.post("/api/v1/groups/join") {
            header("Authorization", user.bearer)
            contentType = MediaType.APPLICATION_JSON
            content = """{"code": "$code"}"""
        }

    private fun ask(
        user: TestUser,
        code: String,
    ): String {
        val body =
            join(user, code)
                .andExpect { status { isAccepted() } }
                .andReturn()
                .response.contentAsString
        return Regex("\"id\"\\s*:\\s*\"([^\"]+)\"").find(body)!!.groupValues[1]
    }

    private fun approve(
        admin: TestUser,
        group: Group,
        requestId: String,
    ): ResultActionsDsl =
        mockMvc.post("/api/v1/groups/${group.id}/join-requests/$requestId/approve") { header("Authorization", admin.bearer) }

    private fun create(user: TestUser): ResultActionsDsl =
        mockMvc.post("/api/v1/groups") {
            header("Authorization", user.bearer)
            contentType = MediaType.APPLICATION_JSON
            content = """{"name": "Trip", "currency": "USD"}"""
        }

    private fun ResultActionsDsl.andExpectRefused(
        code: String,
        message: String,
    ) {
        andExpect {
            status { isConflict() }
            jsonPath("$.error.code") { value(code) }
            jsonPath("$.error.message") { value(message) }
        }
    }
}
