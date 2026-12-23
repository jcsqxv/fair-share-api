package com.devspace.fairshareapi.shared.security

import com.devspace.fairshareapi.expenses.repository.ExpenseRepository
import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.groups.domain.GroupStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.request
import java.time.LocalDate

/**
 * Checks that group data and group actions are limited to the right people:
 * outsiders get nothing, members can read, and only admins can manage.
 */
class AccessControlSecurityTest : ApiSecurityTestBase() {
    @Autowired
    lateinit var expenseRepository: ExpenseRepository

    private lateinit var admin: TestUser
    private lateinit var member: TestUser
    private lateinit var outsider: TestUser
    private lateinit var group: Group

    @BeforeEach
    fun setUp() {
        admin = createUser("admin")
        member = createUser("member")
        outsider = createUser("outsider")
        group = createGroup(admin, member)
    }

    private fun call(
        user: TestUser,
        method: HttpMethod,
        path: String,
        body: String? = null,
    ) = mockMvc.request(method, "/api/v1/groups/${group.id}$path") {
        header("Authorization", user.bearer)
        if (body != null) {
            contentType = MediaType.APPLICATION_JSON
            content = body
        }
    }

    private fun expenseBody() =
        """
        {"title": "Dinner", "amount": 3000, "payers": [{"userId": "${admin.id}"}], "expenseDate": "${LocalDate.now()}",
         "splitType": "EQUAL", "splits": [{"userId": "${admin.id}"}, {"userId": "${member.id}"}]}
        """

    private val roleBody = """{"role": "ADMIN"}"""
    private val durationBody = """{"duration": "ONE_DAY"}"""

    // --- Outsiders ---

    @Test
    fun `outsider cannot read the group, its members, expenses or invites`() {
        listOf("", "/members", "/expenses", "/invites").forEach { path ->
            call(outsider, HttpMethod.GET, path).andExpect { status { isForbidden() } }
        }
    }

    @Test
    fun `outsider cannot create an expense in the group`() {
        call(outsider, HttpMethod.POST, "/expenses", expenseBody()).andExpect { status { isForbidden() } }

        assertEquals(0, expenseRepository.findAllByGroupIdIncludingDeleted(group.id).size)
    }

    @Test
    fun `outsider cannot change the group or its invites`() {
        call(outsider, HttpMethod.PATCH, "", """{"name": "Taken over"}""").andExpect { status { isForbidden() } }
        call(outsider, HttpMethod.POST, "/archive").andExpect { status { isForbidden() } }
        call(outsider, HttpMethod.PATCH, "/members/${outsider.id}/role", roleBody).andExpect { status { isForbidden() } }
        call(outsider, HttpMethod.DELETE, "/members/${member.id}").andExpect { status { isForbidden() } }
        call(outsider, HttpMethod.POST, "/invites/activate", durationBody).andExpect { status { isForbidden() } }

        val unchanged = groupRepository.findById(group.id).orElseThrow()
        assertEquals(group.name, unchanged.name)
        assertEquals(GroupStatus.ACTIVE, unchanged.status)
    }

    // --- Members without admin rights ---

    @Test
    fun `member cannot change group info or archive the group`() {
        call(member, HttpMethod.PATCH, "", """{"name": "Renamed"}""").andExpect { status { isForbidden() } }
        call(member, HttpMethod.POST, "/archive").andExpect { status { isForbidden() } }

        val unchanged = groupRepository.findById(group.id).orElseThrow()
        assertEquals(group.name, unchanged.name)
        assertEquals(GroupStatus.ACTIVE, unchanged.status)
    }

    @Test
    fun `member cannot reactivate an archived group`() {
        groupRepository.save(groupRepository.findById(group.id).orElseThrow().apply { status = GroupStatus.ARCHIVED })

        call(member, HttpMethod.POST, "/reactivate").andExpect { status { isForbidden() } }

        assertEquals(GroupStatus.ARCHIVED, groupRepository.findById(group.id).orElseThrow().status)
    }

    @Test
    fun `member cannot promote themselves or remove others`() {
        call(member, HttpMethod.PATCH, "/members/${member.id}/role", roleBody).andExpect { status { isForbidden() } }
        call(member, HttpMethod.DELETE, "/members/${admin.id}").andExpect { status { isForbidden() } }
    }

    @Test
    fun `member cannot list, activate or deactivate invites`() {
        call(member, HttpMethod.GET, "/invites").andExpect { status { isForbidden() } }
        call(member, HttpMethod.POST, "/invites/activate", durationBody).andExpect { status { isForbidden() } }
        call(member, HttpMethod.POST, "/invites/deactivate", durationBody).andExpect { status { isForbidden() } }
    }

    // --- Controls: the right people still get in ---

    @Test
    fun `member can read the group, its members and expenses, and add an expense`() {
        listOf("", "/members", "/expenses").forEach { path ->
            call(member, HttpMethod.GET, path).andExpect { status { isOk() } }
        }
        call(member, HttpMethod.POST, "/expenses", expenseBody()).andExpect { status { isCreated() } }
    }

    @Test
    fun `admin can manage the group and its invites`() {
        call(admin, HttpMethod.PATCH, "", """{"name": "Renamed"}""").andExpect { status { isOk() } }
        call(admin, HttpMethod.POST, "/invites/activate", durationBody).andExpect { status { isOk() } }
        call(admin, HttpMethod.GET, "/invites").andExpect { status { isOk() } }
        call(admin, HttpMethod.PATCH, "/members/${member.id}/role", roleBody).andExpect { status { isOk() } }
    }
}
