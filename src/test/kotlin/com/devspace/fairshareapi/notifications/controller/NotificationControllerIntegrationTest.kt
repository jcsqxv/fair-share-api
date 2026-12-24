package com.devspace.fairshareapi.notifications.controller

import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.patch
import java.sql.Timestamp
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

/** A person reads and clears their own notifications (FS-042); anyone else's are not found. */
class NotificationControllerIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    private lateinit var ama: TestUser
    private lateinit var kofi: TestUser
    private lateinit var flat: Group
    private lateinit var trip: Group

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        kofi = createUser("Kofi")
        flat = createGroup(ama, kofi)
        trip = createGroup(ama, kofi)
    }

    @Test
    fun `a person lists their own notifications, newest first`() {
        val older = notification(ama, flat, "Kofi added Rent", minutesAgo = 10)
        val newer = notification(ama, trip, "Kofi paid you USD 30.00", minutesAgo = 1, read = true)
        notification(kofi, flat, "Ama added Water", minutesAgo = 0)

        list(ama).andExpect {
            status { isOk() }
            jsonPath("$.content.length()") { value(2) }
            jsonPath("$.content[0].id") { value(newer.toString()) }
            jsonPath("$.content[0].type") { value("SETTLEMENT_INITIATED") }
            jsonPath("$.content[0].title") { value("Kofi paid you USD 30.00") }
            jsonPath("$.content[0].body") { value("Details") }
            jsonPath("$.content[0].groupId") { value(trip.id.toString()) }
            jsonPath("$.content[0].resourceType") { value("SETTLEMENT") }
            jsonPath("$.content[0].read") { value(true) }
            jsonPath("$.content[0].readAt") { exists() }
            jsonPath("$.content[0].createdAt") { exists() }
            jsonPath("$.content[1].id") { value(older.toString()) }
            jsonPath("$.content[1].read") { value(false) }
            jsonPath("$.content[1].readAt") { value(null) }
            jsonPath("$.page.totalElements") { value(2) }
        }
    }

    @Test
    fun `the list can be filtered by read state and by group`() {
        val unreadFlat = notification(ama, flat, "One", minutesAgo = 3)
        notification(ama, flat, "Two", minutesAgo = 2, read = true)
        val unreadTrip = notification(ama, trip, "Three", minutesAgo = 1)

        list(ama, "?read=false").andExpect {
            jsonPath("$.content.length()") { value(2) }
            jsonPath("$.content[0].id") { value(unreadTrip.toString()) }
            jsonPath("$.content[1].id") { value(unreadFlat.toString()) }
        }
        list(ama, "?read=true").andExpect { jsonPath("$.content[0].title") { value("Two") } }
        list(ama, "?groupId=${trip.id}").andExpect {
            jsonPath("$.content.length()") { value(1) }
            jsonPath("$.content[0].id") { value(unreadTrip.toString()) }
        }
        list(ama, "?read=false&groupId=${flat.id}").andExpect {
            jsonPath("$.content.length()") { value(1) }
            jsonPath("$.content[0].id") { value(unreadFlat.toString()) }
        }
        list(ama, "?read=maybe").andExpect { status { isBadRequest() } }
    }

    @Test
    fun `the list is paged, at most 50 to a page, and cannot be sorted`() {
        (1..3).forEach { notification(ama, flat, "N$it", minutesAgo = it.toLong()) }

        list(ama, "?size=2").andExpect {
            jsonPath("$.content.length()") { value(2) }
            jsonPath("$.page.size") { value(2) }
            jsonPath("$.page.totalElements") { value(3) }
        }
        list(ama, "?size=2&page=1").andExpect { jsonPath("$.content[0].title") { value("N3") } }
        list(ama).andExpect { jsonPath("$.page.size") { value(20) } }
        list(ama, "?size=500").andExpect { jsonPath("$.page.size") { value(50) } }
        list(ama, "?sort=title").andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("INVALID_SORT") }
        }
    }

    @Test
    fun `someone with no notifications gets an empty list and a count of nought`() {
        list(kofi).andExpect {
            status { isOk() }
            jsonPath("$.content.length()") { value(0) }
            jsonPath("$.page.totalElements") { value(0) }
        }
        unreadCount(kofi).andExpect {
            status { isOk() }
            jsonPath("$.count") { value(0) }
        }
    }

    @Test
    fun `notifications about a group the person has left are still listed`() {
        notification(kofi, flat, "Ama added Rent", minutesAgo = 1)
        jdbcTemplate.update(
            "UPDATE group_members SET status = 'LEFT', left_at = joined_at WHERE group_id = ? AND user_id = ?",
            flat.id,
            kofi.id,
        )

        list(kofi, "?groupId=${flat.id}").andExpect { jsonPath("$.content.length()") { value(1) } }
    }

    @Test
    fun `the unread count covers only the person's unread notifications`() {
        notification(ama, flat, "One", minutesAgo = 2)
        notification(ama, trip, "Two", minutesAgo = 1)
        notification(ama, flat, "Seen", minutesAgo = 1, read = true)
        notification(kofi, flat, "Kofi's", minutesAgo = 1)

        unreadCount(ama).andExpect { jsonPath("$.count") { value(2) } }
    }

    @Test
    fun `marking a notification read records when, and marking it again keeps the first time`() {
        val id = notification(ama, flat, "Kofi added Rent", minutesAgo = 5)

        markRead(ama, id).andExpect {
            status { isOk() }
            jsonPath("$.id") { value(id.toString()) }
            jsonPath("$.read") { value(true) }
            jsonPath("$.readAt") { exists() }
        }
        val firstReadAt = readAt(id)
        assertThat(firstReadAt).isNotNull()

        markRead(ama, id).andExpect {
            status { isOk() }
            jsonPath("$.read") { value(true) }
        }
        assertThat(readAt(id)).isEqualTo(firstReadAt)
        unreadCount(ama).andExpect { jsonPath("$.count") { value(0) } }
    }

    @Test
    fun `marking everything read reports how many changed and leaves read times alone`() {
        notification(ama, flat, "One", minutesAgo = 3)
        notification(ama, trip, "Two", minutesAgo = 2)
        val seen = notification(ama, flat, "Seen", minutesAgo = 1, read = true)
        val kofis = notification(kofi, flat, "Kofi's", minutesAgo = 1)
        val seenAt = readAt(seen)

        markAllRead(ama).andExpect {
            status { isOk() }
            jsonPath("$.updated") { value(2) }
        }
        unreadCount(ama).andExpect { jsonPath("$.count") { value(0) } }
        assertThat(readAt(seen)).isEqualTo(seenAt)
        assertThat(readAt(kofis)).isNull()

        markAllRead(ama).andExpect { jsonPath("$.updated") { value(0) } }
    }

    @Test
    fun `marking everything read can be limited to one group`() {
        notification(ama, flat, "One", minutesAgo = 2)
        val inTrip = notification(ama, trip, "Two", minutesAgo = 1)

        markAllRead(ama, "?groupId=${flat.id}").andExpect { jsonPath("$.updated") { value(1) } }

        assertThat(readAt(inTrip)).isNull()
        unreadCount(ama).andExpect { jsonPath("$.count") { value(1) } }
    }

    @Test
    fun `someone else's notification, or one that does not exist, is not found`() {
        val kofis = notification(kofi, flat, "Kofi's", minutesAgo = 1)

        markRead(ama, kofis).andExpect {
            status { isNotFound() }
            jsonPath("$.error.code") { value("NOTIFICATION_NOT_FOUND") }
        }
        assertThat(readAt(kofis)).isNull()
        markRead(ama, UUID.randomUUID()).andExpect {
            status { isNotFound() }
            jsonPath("$.error.code") { value("NOTIFICATION_NOT_FOUND") }
        }
    }

    @Test
    fun `every endpoint needs a logged-in person`() {
        val id = notification(ama, flat, "One", minutesAgo = 1)

        mockMvc.get(BASE).andExpect { status { isUnauthorized() } }
        mockMvc.get("$BASE/unread-count").andExpect { status { isUnauthorized() } }
        mockMvc.patch("$BASE/$id/read").andExpect { status { isUnauthorized() } }
        mockMvc.patch("$BASE/read-all").andExpect { status { isUnauthorized() } }
        assertThat(readAt(id)).isNull()
    }

    private fun notification(
        owner: TestUser,
        group: Group,
        title: String,
        minutesAgo: Long,
        read: Boolean = false,
    ): UUID {
        val id = UUID.randomUUID()
        val createdAt = Instant.now().truncatedTo(ChronoUnit.MILLIS).minus(minutesAgo, ChronoUnit.MINUTES)
        jdbcTemplate.update(
            """
            INSERT INTO notifications (id, user_id, group_id, type, title, body, resource_type, resource_id, read, created_at, read_at)
            VALUES (?, ?, ?, 'SETTLEMENT_INITIATED', ?, 'Details', 'SETTLEMENT', ?, ?, ?, ?)
            """.trimIndent(),
            id,
            owner.id,
            group.id,
            title,
            UUID.randomUUID(),
            read,
            Timestamp.from(createdAt),
            if (read) Timestamp.from(createdAt.plusSeconds(30)) else null,
        )
        return id
    }

    private fun readAt(id: UUID): Instant? =
        jdbcTemplate.queryForObject("SELECT read_at FROM notifications WHERE id = ?", Timestamp::class.java, id)?.toInstant()

    private fun list(
        caller: TestUser,
        query: String = "",
    ): ResultActionsDsl = mockMvc.get("$BASE$query") { header("Authorization", caller.bearer) }

    private fun unreadCount(caller: TestUser): ResultActionsDsl =
        mockMvc.get("$BASE/unread-count") { header("Authorization", caller.bearer) }

    private fun markRead(
        caller: TestUser,
        id: UUID,
    ): ResultActionsDsl = mockMvc.patch("$BASE/$id/read") { header("Authorization", caller.bearer) }

    private fun markAllRead(
        caller: TestUser,
        query: String = "",
    ): ResultActionsDsl = mockMvc.patch("$BASE/read-all$query") { header("Authorization", caller.bearer) }

    private companion object {
        const val BASE = "/api/v1/notifications"
    }
}
