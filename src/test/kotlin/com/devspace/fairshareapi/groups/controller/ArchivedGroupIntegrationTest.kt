package com.devspace.fairshareapi.groups.controller

import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.groups.domain.GroupInvite
import com.devspace.fairshareapi.groups.domain.GroupStatus
import com.devspace.fairshareapi.groups.domain.InviteCodeDuration
import com.devspace.fairshareapi.groups.repository.GroupInviteRepository
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertAll
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.request
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

class ArchivedGroupIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var groupInviteRepository: GroupInviteRepository

    private data class Action(
        val method: HttpMethod,
        val path: String,
        val body: String? = null,
    )

    private data class Result(
        val status: Int,
        val body: String,
    )

    private lateinit var admin: TestUser
    private lateinit var member: TestUser
    private lateinit var outsider: TestUser
    private lateinit var activeGroup: Group
    private lateinit var archivedGroup: Group

    private val durationBody = """{"duration": "ONE_DAY"}"""

    @BeforeEach
    fun setUp() {
        admin = createUser("admin")
        member = createUser("member")
        outsider = createUser("outsider")
        activeGroup = createGroup(admin, member)
        archivedGroup = createGroup(admin, member)
        archivedGroup.status = GroupStatus.ARCHIVED
        archivedGroup = groupRepository.save(archivedGroup)
    }

    @Test
    fun `every blocked change to an archived group returns ARCHIVED_GROUP`() {
        assertAll(
            blockedActions().map { action ->
                { assertArchived("$action", call(admin, archivedGroup.id, action)) }
            },
        )
    }

    @Test
    fun `joining an archived group returns ARCHIVED_GROUP`() {
        val invite = saveInvite()

        assertArchived("join", send(outsider, HttpMethod.POST, "/join", """{"code": "${invite.code}"}"""))
    }

    @Test
    fun `an outsider gets the same 403 for an active, archived or missing group`() {
        val actions = blockedActions() + readActions() + reactivate + deactivateInvite

        assertAll(
            actions.map { action ->
                {
                    val active = call(outsider, activeGroup.id, action)
                    assertEquals(403, active.status, "$action")
                    assertEquals(active, call(outsider, archivedGroup.id, action), "archived: $action")
                    assertEquals(active, call(outsider, UUID.randomUUID(), action), "missing: $action")
                }
            },
        )
    }

    @Test
    fun `an archived group can still be viewed, have invites deactivated and be reactivated`() {
        saveInvite()

        (readActions() + deactivateInvite).forEach { action ->
            assertEquals(200, call(admin, archivedGroup.id, action).status, "$action")
        }
        assertTrue(call(admin, archivedGroup.id, reactivate).status in 200..299)
        assertEquals(GroupStatus.ACTIVE, groupRepository.findById(archivedGroup.id).orElseThrow().status)
    }

    private val reactivate = Action(HttpMethod.POST, "/reactivate")
    private val deactivateInvite = Action(HttpMethod.POST, "/invites/deactivate", durationBody)

    private fun readActions() = listOf("", "/members", "/expenses", "/invites").map { Action(HttpMethod.GET, it) }

    private fun blockedActions() =
        listOf(
            Action(HttpMethod.PATCH, "", """{"name": "Renamed"}"""),
            Action(HttpMethod.POST, "/archive"),
            Action(HttpMethod.PATCH, "/members/${member.id}/role", """{"role": "ADMIN"}"""),
            Action(HttpMethod.DELETE, "/members/${member.id}"),
            Action(HttpMethod.POST, "/leave"),
            Action(HttpMethod.POST, "/invites/activate", durationBody),
            Action(
                HttpMethod.POST,
                "/expenses",
                """
                {"title": "Dinner", "amount": 3000, "payers": [{"userId": "${admin.id}"}], "expenseDate": "${LocalDate.now()}",
                 "splitType": "EQUAL", "splits": [{"userId": "${admin.id}"}, {"userId": "${member.id}"}]}
                """.trimIndent(),
            ),
        )

    private fun assertArchived(
        label: String,
        result: Result,
    ) {
        assertEquals(400, result.status, label)
        assertTrue(result.body.contains(""""code":"ARCHIVED_GROUP""""), "$label: ${result.body}")
    }

    private fun call(
        user: TestUser,
        groupId: UUID,
        action: Action,
    ): Result = send(user, action.method, "/$groupId${action.path}", action.body)

    private fun send(
        user: TestUser,
        method: HttpMethod,
        path: String,
        body: String?,
    ): Result {
        val response =
            mockMvc
                .request(method, "/api/v1/groups$path") {
                    header("Authorization", user.bearer)
                    if (body != null) {
                        contentType = MediaType.APPLICATION_JSON
                        content = body
                    }
                }.andReturn()
                .response
        return Result(response.status, response.contentAsString)
    }

    private fun saveInvite(): GroupInvite =
        groupInviteRepository.save(
            GroupInvite(
                group = archivedGroup,
                duration = InviteCodeDuration.ONE_DAY,
                code = UUID.randomUUID().toString().take(22),
                expiresAt = Instant.now().plusSeconds(3600),
                active = true,
                createdBy = admin.user,
            ),
        )
}
