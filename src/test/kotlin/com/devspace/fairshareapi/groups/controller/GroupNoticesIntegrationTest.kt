package com.devspace.fairshareapi.groups.controller

import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.notifications.shown
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import com.jayway.jsonpath.JsonPath
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.post
import java.util.UUID

/** The group is told when someone joins, and when it is archived or reactivated. */
class GroupNoticesIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    // Ama is the admin; Kofi is a member
    private lateinit var ama: TestUser
    private lateinit var kofi: TestUser
    private lateinit var group: Group

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        kofi = createUser("Kofi")
        group = createGroup(ama, kofi)
    }

    @Test
    fun `the members already there are told in the app when someone joins`() {
        val yaw = createUser("Yaw")
        val code =
            JsonPath
                .read<String>(
                    mockMvc
                        .post("/api/v1/groups/${group.id}/invites/activate") {
                            header("Authorization", ama.bearer)
                            contentType = MediaType.APPLICATION_JSON
                            content = """{"duration": "ONE_DAY"}"""
                        }.andExpect { status { isOk() } }
                        .andReturn()
                        .response.contentAsString,
                    "$.url",
                ).substringAfterLast('/')

        mockMvc
            .post("/api/v1/groups/join") {
                header("Authorization", yaw.bearer)
                contentType = MediaType.APPLICATION_JSON
                content = """{"code": "$code"}"""
            }.andExpect { status { isOk() } }

        val notices = notices("MEMBER_JOINED")
        assertThat(notices.map { it["user_id"] }).containsExactlyInAnyOrder(ama.id, kofi.id)
        notices.forEach {
            assertThat(it["title"]).isEqualTo("Yaw joined ${group.name}")
            assertThat(it["resource_type"]).isEqualTo("MEMBER")
        }
        // In the app only: joining is too common to email about
        assertThat(emails("MEMBER_JOINED")).isEmpty()
    }

    @Test
    fun `everyone but the admin who did it is told when the group is archived, and again when it is reactivated`() {
        post("archive")

        val archived = notices("GROUP_ARCHIVED")
        assertThat(archived.map { it["user_id"] }).containsExactly(kofi.id)
        assertThat(archived.single()["title"]).isEqualTo("Ama archived ${group.name}")
        assertThat(archived.single()["body"]).isEqualTo("Nothing can be added or changed until an admin reactivates it.")
        assertThat(archived.single()["resource_type"]).isEqualTo("GROUP")
        assertThat(emails("GROUP_ARCHIVED")).containsExactly(kofi.id)

        post("reactivate")

        val reactivated = notices("GROUP_REACTIVATED")
        assertThat(reactivated.map { it["user_id"] }).containsExactly(kofi.id)
        assertThat(reactivated.single()["title"]).isEqualTo("Ama reactivated ${group.name}")
        assertThat(emails("GROUP_REACTIVATED")).containsExactly(kofi.id)
    }

    @Test
    fun `a refused archive tells nobody`() {
        mockMvc
            .post("/api/v1/groups/${group.id}/archive") { header("Authorization", kofi.bearer) }
            .andExpect { status { isForbidden() } }

        assertThat(notices("GROUP_ARCHIVED")).isEmpty()
        assertThat(emails("GROUP_ARCHIVED")).isEmpty()
    }

    private fun post(change: String) {
        mockMvc
            .post("/api/v1/groups/${group.id}/$change") { header("Authorization", ama.bearer) }
            .andExpect { status { is2xxSuccessful() } }
    }

    private fun notices(type: String): List<Map<String, Any?>> =
        jdbcTemplate.queryForList(
            "SELECT user_id, ${shown(
                "title",
            )} AS title, ${shown("body")} AS body, resource_type FROM notifications WHERE group_id = ? AND type = ?",
            group.id,
            type,
        )

    private fun emails(type: String): List<UUID?> =
        jdbcTemplate.queryForList(
            "SELECT user_id FROM email_outbox WHERE group_id = ? AND notification_type = ?",
            UUID::class.java,
            group.id,
            type,
        )
}
