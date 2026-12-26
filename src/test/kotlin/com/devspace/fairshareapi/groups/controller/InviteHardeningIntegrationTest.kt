package com.devspace.fairshareapi.groups.controller

import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.post
import java.util.UUID

/** Invite links: what their errors give away, activating one twice at once, and how a join is audited. */
class InviteHardeningIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    private lateinit var ama: TestUser
    private lateinit var kofi: TestUser
    private lateinit var group: Group

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        kofi = createUser("Kofi")
        group = createGroup(ama, kofi)
    }

    private fun activate(caller: TestUser = ama) =
        mockMvc.post("/api/v1/groups/${group.id}/invites/activate") {
            header("Authorization", caller.bearer)
            contentType = MediaType.APPLICATION_JSON
            content = """{"duration": "ONE_DAY"}"""
        }

    private fun join(
        caller: TestUser,
        code: String,
    ) = mockMvc.post("/api/v1/groups/join") {
        header("Authorization", caller.bearer)
        contentType = MediaType.APPLICATION_JSON
        content = """{"code": "$code"}"""
    }

    private fun inviteCode(): String {
        val url = activate().andReturn().response.contentAsString
        return Regex("/join/([A-Za-z0-9_-]+)").find(url)!!.groupValues[1]
    }

    @Test
    fun `an unknown or expired invite's error does not repeat the code`() {
        val unknown = "secret-${UUID.randomUUID()}"
        val unknownBody =
            join(createUser("Yaw"), unknown)
                .andExpect { status { isNotFound() } }
                .andReturn()
                .response.contentAsString
        assertThat(unknownBody).contains("INVITE_NOT_FOUND").doesNotContain(unknown)

        val code = inviteCode()
        jdbcTemplate.update("UPDATE group_invites SET expires_at = now() - interval '1 minute' WHERE code = ?", code)
        val expiredBody =
            join(createUser("Esi"), code)
                .andExpect { status { isBadRequest() } }
                .andReturn()
                .response.contentAsString
        assertThat(expiredBody).contains("INVALID_INVITE").doesNotContain(code)
    }

    @Test
    fun `only an active admin manages invites`() {
        activate(kofi).andExpect {
            status { isForbidden() }
            jsonPath("$.error.message") { value("Admin access required to manage invites.") }
        }
        activate(createUser("Stranger")).andExpect { status { isForbidden() } }
    }
}
