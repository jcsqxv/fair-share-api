package com.devspace.fairshareapi.groups.controller

import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.groups.domain.GroupInvite
import com.devspace.fairshareapi.groups.domain.InviteCodeDuration
import com.devspace.fairshareapi.groups.repository.GroupInviteRepository
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.endsWith
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import java.time.Instant
import java.util.UUID

class GroupInviteListIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var groupInviteRepository: GroupInviteRepository

    private lateinit var admin: TestUser
    private lateinit var member: TestUser
    private lateinit var group: Group

    @BeforeEach
    fun setUp() {
        admin = createUser("admin")
        member = createUser("member")
        group = createGroup(admin, member)
    }

    @Test
    fun `a deactivated invite is not listed but is kept`() {
        val deactivated = saveInvite(InviteCodeDuration.ONE_DAY, active = false)

        listInvites(admin).andExpect {
            status { isOk() }
            jsonPath("$.links.length()") { value(0) }
        }
        assertTrue(groupInviteRepository.existsById(deactivated.id))
    }

    @Test
    fun `an expired invite that was never deactivated is not listed`() {
        saveInvite(InviteCodeDuration.ONE_DAY, expiresInSeconds = -60)

        listInvites(admin).andExpect {
            status { isOk() }
            jsonPath("$.links.length()") { value(0) }
        }
    }

    @Test
    fun `only live invites are listed, shortest duration first`() {
        saveInvite(InviteCodeDuration.THIRTY_DAYS, active = false)
        val thirtyDays = saveInvite(InviteCodeDuration.THIRTY_DAYS)
        val sixHours = saveInvite(InviteCodeDuration.SIX_HOURS)

        listInvites(admin).andExpect {
            status { isOk() }
            jsonPath("$.links[*].duration", contains("SIX_HOURS", "THIRTY_DAYS"))
            jsonPath("$.links[*].url", contains(endsWith(sixHours.code), endsWith(thirtyDays.code)))
        }
    }

    @Test
    fun `an ordinary member cannot list invites`() {
        saveInvite(InviteCodeDuration.ONE_DAY)

        listInvites(member).andExpect { status { isForbidden() } }
    }

    private fun listInvites(user: TestUser): ResultActionsDsl =
        mockMvc.get("/api/v1/groups/${group.id}/invites") {
            header("Authorization", user.bearer)
        }

    private fun saveInvite(
        duration: InviteCodeDuration,
        active: Boolean = true,
        expiresInSeconds: Long = 3600,
    ): GroupInvite =
        groupInviteRepository.saveAndFlush(
            GroupInvite(
                group = group,
                duration = duration,
                code = UUID.randomUUID().toString().take(22),
                expiresAt = Instant.now().plusSeconds(expiresInSeconds),
                active = active,
                createdBy = admin.user,
            ),
        )
}
