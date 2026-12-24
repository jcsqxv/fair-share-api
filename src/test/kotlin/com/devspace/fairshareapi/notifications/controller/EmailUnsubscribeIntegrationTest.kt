package com.devspace.fairshareapi.notifications.controller

import com.devspace.fairshareapi.notifications.domain.EmailCategory
import com.devspace.fairshareapi.notifications.service.UnsubscribeTokens
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post

/** The signed link at the foot of every email turns that kind of email off, without logging in (FS-041). */
class EmailUnsubscribeIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var tokens: UnsubscribeTokens

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    private lateinit var ama: TestUser
    private lateinit var kofi: TestUser

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        kofi = createUser("Kofi")
    }

    @Test
    fun `an activity link turns off only activity emails, with no login`() {
        unsubscribe(tokens.issue(ama.id, EmailCategory.ACTIVITY)).andExpect {
            status { isOk() }
            jsonPath("$.unsubscribed") { value("ACTIVITY") }
        }

        assertThat(settings(ama)).isEqualTo(false to true)
        assertThat(settings(kofi)).isEqualTo(true to true)
    }

    @Test
    fun `a reminders link turns off only reminder emails, and using it again is fine`() {
        val token = tokens.issue(ama.id, EmailCategory.REMINDERS)

        unsubscribe(token).andExpect { status { isOk() } }
        unsubscribe(token).andExpect {
            status { isOk() }
            jsonPath("$.unsubscribed") { value("REMINDERS") }
        }
        assertThat(settings(ama)).isEqualTo(true to false)
    }

    @Test
    fun `a mail app's one-click unsubscribe works`() {
        // RFC 8058: the app posts this form body to the link from the List-Unsubscribe header
        val token = tokens.issue(ama.id, EmailCategory.ACTIVITY)
        mockMvc
            .post("/api/v1/email/unsubscribe?token=$token") {
                contentType = MediaType.APPLICATION_FORM_URLENCODED
                content = "List-Unsubscribe=One-Click"
            }.andExpect { status { isOk() } }

        assertThat(settings(ama)).isEqualTo(false to true)
    }

    @Test
    fun `a changed, forged or garbled token is refused and changes nothing`() {
        val token = tokens.issue(ama.id, EmailCategory.ACTIVITY)
        val signature = token.substringAfterLast('.')
        val forUser = token.substringBeforeLast('.')

        val refused =
            listOf(
                // Someone else's id with Ama's signature
                forUser.replace(ama.id.toString(), kofi.id.toString()) + ".$signature",
                // Ama's id, but reminders instead of activity
                forUser.replace("ACTIVITY", "REMINDERS") + ".$signature",
                "$forUser.${signature.reversed()}",
                "not-a-token",
                "",
            )
        refused.forEach {
            unsubscribe(it).andExpect {
                status { isBadRequest() }
                jsonPath("$.error.code") { value("INVALID_UNSUBSCRIBE_TOKEN") }
            }
        }
        assertThat(settings(ama)).isEqualTo(true to true)
        assertThat(settings(kofi)).isEqualTo(true to true)
    }

    @Test
    fun `opening the link without posting changes nothing`() {
        // Mail scanners follow links in emails; only a POST unsubscribes
        val token = tokens.issue(ama.id, EmailCategory.ACTIVITY)

        mockMvc.get("/api/v1/email/unsubscribe?token=$token").andExpect { status { is4xxClientError() } }
        assertThat(settings(ama)).isEqualTo(true to true)
    }

    private fun unsubscribe(token: String): ResultActionsDsl = mockMvc.post("/api/v1/email/unsubscribe") { param("token", token) }

    private fun settings(user: TestUser): Pair<Boolean, Boolean> =
        jdbcTemplate.queryForMap("SELECT activity_emails, reminder_emails FROM users WHERE id = ?", user.id).let {
            (it["activity_emails"] as Boolean) to (it["reminder_emails"] as Boolean)
        }
}
