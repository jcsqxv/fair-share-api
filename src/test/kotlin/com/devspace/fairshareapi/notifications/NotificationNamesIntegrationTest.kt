package com.devspace.fairshareapi.notifications

import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.notifications.scheduler.EmailOutboxJob
import com.devspace.fairshareapi.notifications.service.EmailSender
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import com.devspace.fairshareapi.users.domain.DELETED_USER_NAME
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.argThat
import org.mockito.kotlin.verify
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.patch
import org.springframework.test.web.servlet.post
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

/** A notification names the person who acted as they are now, not as they were when it was sent. */
class NotificationNamesIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var job: EmailOutboxJob

    @MockitoBean
    private lateinit var emailSender: EmailSender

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
    fun `a renamed person is shown under their new name`() {
        kofiAddsExpense("Dinner")
        rename(kofi, "Kofi Mensah")

        mockMvc.get("/api/v1/notifications") { header("Authorization", ama.bearer) }.andExpect {
            status { isOk() }
            jsonPath("$.content[0].title") { value("Kofi Mensah added Dinner") }
        }
    }

    @Test
    fun `marking a notification read shows the current name too`() {
        kofiAddsExpense("Dinner")
        rename(kofi, "Kofi Mensah")
        val id = jdbcTemplate.queryForObject("SELECT id FROM notifications WHERE user_id = ?", UUID::class.java, ama.id)

        mockMvc.patch("/api/v1/notifications/$id/read") { header("Authorization", ama.bearer) }.andExpect {
            status { isOk() }
            jsonPath("$.title") { value("Kofi Mensah added Dinner") }
        }
    }

    @Test
    fun `a queued email names the person as they are when it is sent`() {
        mockMvc
            .post("/api/v1/groups/${group.id}/leave") { header("Authorization", kofi.bearer) }
            .andExpect { status { isNoContent() } }
        rename(kofi, "Deleted user")

        job.run(Instant.now())

        verify(emailSender).send(argThat { to == ama.user.email && subject == "Deleted user left ${group.name}" })
    }

    @Test
    fun `text people typed can't take the place of the name`() {
        kofiAddsExpense("\uE000 Dinner")

        mockMvc.get("/api/v1/notifications") { header("Authorization", ama.bearer) }.andExpect {
            jsonPath("$.content[0].title") { value("Kofi added  Dinner") }
        }
    }

    @Test
    fun `a notification says who it is about, by id and current name only`() {
        kofiAddsExpense("Dinner")
        rename(kofi, "Kofi Mensah")

        mockMvc.get("/api/v1/notifications") { header("Authorization", ama.bearer) }.andExpect {
            jsonPath("$.content[0].actor.id") { value(kofi.id.toString()) }
            jsonPath("$.content[0].actor.displayName") { value("Kofi Mensah") }
            jsonPath("$.content[0].actor.length()") { value(2) }
        }
    }

    @Test
    fun `a deleted person keeps their id and shows as a deleted user`() {
        kofiAddsExpense("Dinner")
        rename(kofi, DELETED_USER_NAME)

        mockMvc.get("/api/v1/notifications") { header("Authorization", ama.bearer) }.andExpect {
            jsonPath("$.content[0].actor.id") { value(kofi.id.toString()) }
            jsonPath("$.content[0].actor.displayName") { value(DELETED_USER_NAME) }
        }
    }

    @Test
    fun `a notification about nobody in particular has no actor`() {
        kofiAddsExpense("Dinner")
        jdbcTemplate.update("UPDATE notifications SET actor_id = NULL WHERE user_id = ?", ama.id)

        mockMvc.get("/api/v1/notifications") { header("Authorization", ama.bearer) }.andExpect {
            jsonPath("$.content[0].id") { exists() }
            jsonPath("$.content[0].actor") { value(null) }
        }
    }

    private fun kofiAddsExpense(title: String) {
        val today = LocalDate.now(ZoneOffset.UTC)
        mockMvc
            .post("/api/v1/groups/${group.id}/expenses") {
                header("Authorization", kofi.bearer)
                contentType = MediaType.APPLICATION_JSON
                content =
                    """
                    {"title": "$title", "amount": 600, "expenseDate": "$today",
                     "payers": [{"userId":"${kofi.id}"}], "splitType": "EXACT",
                     "splits": [{"userId":"${ama.id}","amount":300}, {"userId":"${kofi.id}","amount":300}]}
                    """.trimIndent()
            }.andExpect { status { isCreated() } }
    }

    private fun rename(
        user: TestUser,
        name: String,
    ) {
        jdbcTemplate.update("UPDATE users SET display_name = ? WHERE id = ?", name, user.id)
    }
}
