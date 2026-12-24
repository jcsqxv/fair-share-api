package com.devspace.fairshareapi.notifications.scheduler

import com.devspace.fairshareapi.notifications.service.EmailSender
import com.devspace.fairshareapi.notifications.service.PermanentEmailFailure
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.argThat
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.bean.override.mockito.MockitoBean
import java.sql.Timestamp
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

/** The job that sends the emails waiting in the outbox (FS-039). */
class EmailOutboxJobIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var job: EmailOutboxJob

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @MockitoBean
    private lateinit var emailSender: EmailSender

    private lateinit var ama: TestUser
    private lateinit var kofi: TestUser

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        kofi = createUser("Kofi")
    }

    @Test
    fun `an email saved before a restart is sent on the next run, to the person's current address`() {
        val id = email(ama, subject = "Kofi paid you USD 30.00", body = "Confirm it once you've received it, or dispute it.")
        jdbcTemplate.update("UPDATE users SET email = ? WHERE id = ?", "ama-new-${ama.id}@example.com", ama.id)
        val now = Instant.now()

        job.run(now)

        // Wrapped in the email layout (FS-041), which EmailRendererTest covers
        verify(emailSender).send(
            argThat {
                to == "ama-new-${ama.id}@example.com" &&
                    subject == "Kofi paid you USD 30.00" &&
                    text.contains("Confirm it once you've received it, or dispute it.") &&
                    html.contains("Confirm it once you&#39;ve received it, or dispute it.")
            },
        )
        val row = row(id)
        assertThat(row["status"]).isEqualTo("SENT")
        assertThat(row["attempts"]).isEqualTo(1)
        assertThat((row["sent_at"] as Timestamp).toInstant()).isCloseTo(now, within())
    }

    @Test
    fun `an email is sent once, and not before it is due`() {
        val sent = email(ama)
        val later = email(kofi, nextAttemptAt = Instant.now().plus(Duration.ofMinutes(5)))

        job.run(Instant.now())
        job.run(Instant.now())

        verify(emailSender).send(argThat { to == ama.user.email })
        verify(emailSender, never()).send(argThat { to == kofi.user.email })
        assertThat(row(sent)["status"]).isEqualTo("SENT")
        assertThat(row(later)["status"]).isEqualTo("PENDING")
    }

    @Test
    fun `a failed send is tried again after a growing wait, and given up after six attempts`() {
        val id = email(ama)
        doThrow(IllegalStateException("Provider refused the connection")).whenever(emailSender).send(any())
        var now = Instant.now()

        listOf(1L, 2L, 4L, 8L, 16L).forEachIndexed { index, minutes ->
            job.run(now)
            val row = row(id)
            assertThat(row["status"]).isEqualTo("PENDING")
            assertThat(row["attempts"]).isEqualTo(index + 1)
            assertThat(row["last_error"]).isEqualTo("Provider refused the connection")
            val next = (row["next_attempt_at"] as Timestamp).toInstant()
            assertThat(next).isCloseTo(now.plus(Duration.ofMinutes(minutes)), within())

            // Not due again until then
            job.run(next.minusSeconds(1))
            assertThat(row(id)["attempts"]).isEqualTo(index + 1)
            now = next
        }

        job.run(now)
        val row = row(id)
        assertThat(row["status"]).isEqualTo("FAILED")
        assertThat(row["attempts"]).isEqualTo(6)
        assertThat(row["sent_at"]).isNull()
    }

    @Test
    fun `a permanent failure, such as a refused address, is given up at once`() {
        val id = email(ama)
        doThrow(PermanentEmailFailure("Address rejected")).whenever(emailSender).send(any())

        job.run(Instant.now())

        val row = row(id)
        assertThat(row["status"]).isEqualTo("FAILED")
        assertThat(row["attempts"]).isEqualTo(1)
        assertThat(row["last_error"]).isEqualTo("Address rejected")
    }

    @Test
    fun `one email failing doesn't stop the others`() {
        val failing = email(ama)
        val fine = email(kofi)
        doThrow(IllegalStateException("Mailbox full")).whenever(emailSender).send(argThat { to == ama.user.email })

        job.run(Instant.now())

        assertThat(row(failing)["status"]).isEqualTo("PENDING")
        assertThat(row(fine)["status"]).isEqualTo("SENT")
    }

    private fun email(
        user: TestUser,
        subject: String = "Ama added Rent",
        body: String = "USD 1,200.00",
        nextAttemptAt: Instant = Instant.now().minusSeconds(1),
    ): UUID {
        val id = UUID.randomUUID()
        jdbcTemplate.update(
            """
            INSERT INTO email_outbox (id, user_id, notification_type, subject, body, next_attempt_at)
            VALUES (?, ?, 'EXPENSE_ADDED', ?, ?, ?)
            """.trimIndent(),
            id,
            user.id,
            subject,
            body,
            Timestamp.from(nextAttemptAt),
        )
        return id
    }

    private fun row(id: UUID): Map<String, Any?> = jdbcTemplate.queryForMap("SELECT * FROM email_outbox WHERE id = ?", id)

    private fun within() =
        org.assertj.core.api.Assertions
            .within(1, ChronoUnit.SECONDS)
}
