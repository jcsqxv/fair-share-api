package com.devspace.fairshareapi.comments

import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.groups.domain.MemberStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpMethod
import java.sql.Connection
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.sql.DataSource

/** Who is told about comments, and how one unread notification gathers them. */
class CommentNotificationIntegrationTest : CommentTestBase() {
    @Autowired
    private lateinit var dataSource: DataSource

    private val executor = Executors.newFixedThreadPool(2)

    // Ama is the admin and paid for a taxi that Kofi added
    private lateinit var ama: TestUser
    private lateinit var kofi: TestUser
    private lateinit var esi: TestUser
    private lateinit var yaw: TestUser
    private lateinit var group: Group
    private lateinit var taxiId: UUID
    private lateinit var taxi: String

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        kofi = createUser("Kofi")
        esi = createUser("Esi")
        yaw = createUser("Yaw")
        group = newGroup(ama, kofi, esi, yaw)
        val shares = listOf(ama, kofi, esi, yaw).map { it to 1000L }
        val body = expenseBody(listOf(ama to 4000L), shares, title = "Taxi home")
        taxiId = UUID.fromString(send(HttpMethod.POST, kofi, "/groups/${group.id}/expenses", body).ok().json.read("$.id"))
        taxi = expense(taxiId)
    }

    @AfterEach
    fun stop() {
        executor.shutdownNow()
    }

    @Test
    fun `who added an expense, its payers, open objectors and everyone whose comment is there are told, only in the app`() {
        val ofEsi = group.said(esi, taxi, "One")
        assertThat(told()).containsExactlyInAnyOrder(ama, kofi)

        group.objectTo(yaw, taxiId).ok()
        group.said(kofi, taxi, "Two")
        assertThat(told()).containsExactlyInAnyOrder(ama, kofi, esi, yaw)

        // Neither someone whose comment and objection are gone nor someone who left
        clear()
        group.deleteComment(esi, taxi, ofEsi).ok()
        group.act(yaw, taxiId, objectionOf(yaw, taxiId), "accept").ok()
        group.said(kofi, taxi, "Three")
        assertThat(told()).containsExactly(ama)
        clear()
        group.setStatus(ama, MemberStatus.LEFT)
        group.said(esi, taxi, "Four")
        assertThat(told()).containsExactly(kofi)

        assertThat(
            jdbcTemplate.queryForObject("SELECT count(*) FROM email_outbox WHERE notification_type = 'COMMENT_ADDED'", Long::class.java),
        ).isZero()
    }

    @Test
    fun `the two people of a payment are told, and everyone reads which payment it is`() {
        val paid = payment(group.sendPayment(esi, ama, 1000))
        group.said(yaw, paid, "Is this for November?")
        group.said(kofi, paid, "Yes")

        assertThat(titles(esi)).containsExactly("Kofi and Yaw commented on your payment of USD 10.00")
        assertThat(titles(ama)).containsExactly("Kofi and Yaw commented on the payment of USD 10.00 to you")
        assertThat(titles(yaw)).containsExactly("Kofi commented on a payment of USD 10.00")
        assertThat(titles(kofi)).isEmpty()
    }

    @Test
    fun `an unread notification gathers comments and moves to the top, and a read one is followed by a new one`() {
        group.said(kofi, taxi, "First")
        val lunch = expense(group.add(ama, listOf(ama to 100L), listOf(ama to 100L)))
        group.said(kofi, lunch, "Other")
        val first = commentsOf(ama).single { it.title == "Kofi commented on Taxi home" }
        assertThat(first.body).isEqualTo("First")

        group.said(esi, taxi, "Second")
        group.said(kofi, taxi, "Third\nline")
        assertThat(commentsOf(ama).first()).isEqualTo(Shown(first.id, "Kofi and Esi commented on Taxi home", "Third\nline", false))
        group.said(yaw, taxi, "Fourth")
        assertThat(commentsOf(ama).first()).isEqualTo(Shown(first.id, "Yaw and 2 others commented on Taxi home", "Fourth", false))
        assertThat(unread(ama)).isEqualTo(2)

        read(ama, first.id)
        group.said(esi, taxi, "Fifth")
        val (new, old) = commentsOf(ama).filter { "Taxi home" in it.title }
        assertThat(new.title to new.body).isEqualTo("Esi commented on Taxi home" to "Fifth")
        assertThat(old).isEqualTo(Shown(first.id, "Yaw and 2 others commented on Taxi home", "Fourth", true))
    }

    @Test
    fun `both names are the current ones, and both can be searched for`() {
        group.said(esi, taxi, "One")
        group.said(kofi, taxi, "Two")
        jdbcTemplate.update("UPDATE users SET display_name = 'Esi Mensah' WHERE id = ?", esi.id)

        assertThat(titles(ama)).containsExactly("Kofi and Esi Mensah commented on Taxi home")
        assertThat(search(ama, "kofi and esi mensah comm")).hasSize(1)
        assertThat(search(ama, "yaw comm")).isEmpty()
    }

    @Test
    fun `without a deleted comment it shows the newest that is left, or goes`() {
        val one = group.said(esi, taxi, "One")
        val two = group.said(yaw, taxi, "Two")
        val three = group.said(esi, taxi, "Three")

        group.deleteComment(ama, taxi, three).ok()
        assertThat(commentsOf(ama).map { it.title to it.body }).containsExactly("Yaw and Esi commented on Taxi home" to "Two")
        group.deleteComment(yaw, taxi, two).ok()
        assertThat(commentsOf(ama).map { it.title to it.body }).containsExactly("Esi commented on Taxi home" to "One")
        group.deleteComment(esi, taxi, one).ok()
        assertThat(commentsOf(ama)).isEmpty()
        assertThat(unread(ama)).isZero()
    }

    @Test
    fun `one that was read stays, without the deleted text`() {
        val one = group.said(esi, taxi, "One")
        val two = group.said(yaw, taxi, "Two")
        read(ama, commentsOf(ama).single().id)

        group.deleteComment(yaw, taxi, two).ok()
        assertThat(commentsOf(ama).map { Triple(it.title, it.body, it.read) })
            .containsExactly(Triple("Esi commented on Taxi home", "One", true))
        group.deleteComment(esi, taxi, one).ok()
        assertThat(commentsOf(ama).map { Triple(it.title, it.body, it.read) })
            .containsExactly(Triple("Esi commented on Taxi home", null, true))
    }

    @Test
    fun `two comments at the same moment make one notification`() {
        // A person's first request also updates their profile
        listOf(esi, yaw).forEach { group.comments(it, taxi).ok() }
        repeat(5) { round ->
            clear()
            val start = CyclicBarrier(2)
            listOf(esi, yaw)
                .map { person ->
                    executor.submit(
                        Callable {
                            start.await(10, TimeUnit.SECONDS)
                            group.comment(person, taxi, "Round $round")
                        },
                    )
                }.forEach { it.get(20, TimeUnit.SECONDS).ok() }

            assertThat(titles(ama).single()).isIn("Esi and Yaw commented on Taxi home", "Yaw and Esi commented on Taxi home")
        }
    }

    @Test
    fun `a comment that waits for the notification to be marked read makes a new one`() {
        group.said(esi, taxi, "One")
        group.comments(yaw, taxi).ok()

        val answer =
            meanwhile(
                change = {
                    it.run(
                        "UPDATE notifications SET read = true, read_at = now() WHERE type = 'COMMENT_ADDED' AND user_id = ?",
                        ama.id,
                    )
                },
                request = { group.comment(yaw, taxi, "Two") },
            )

        answer.ok()
        assertThat(commentsOf(ama).map { Triple(it.title, it.body, it.read) }).containsExactly(
            Triple("Yaw commented on Taxi home", "Two", false),
            Triple("Esi commented on Taxi home", "One", true),
        )
    }

    @Test
    fun `opening an expense reads its notifications and its comments, and no others`() {
        val lunch = group.add(kofi, listOf(kofi to 100L), listOf(ama to 100L))
        group.said(esi, taxi, "One")
        group.said(esi, expense(lunch), "Two")
        val ofKofi = unread(kofi)
        assertThat(unreadAbout(ama, taxiId)).containsExactlyInAnyOrder("EXPENSE_ADDED", "COMMENT_ADDED")
        val aboutLunch = unreadAbout(ama, lunch)
        assertThat(aboutLunch).contains("EXPENSE_ADDED")

        val answer = send(HttpMethod.PATCH, ama, "/notifications/read-all?groupId=${group.id}&resourceId=$taxiId").ok()

        assertThat(answer.json.read<Int>("$.updated")).isEqualTo(2)
        assertThat(unreadAbout(ama, taxiId)).isEmpty()
        assertThat(unreadAbout(ama, lunch)).isEqualTo(aboutLunch)
        assertThat(unread(kofi)).isEqualTo(ofKofi).isPositive()
    }

    @Test
    fun `marking read what a comment changes at the same moment leaves it unread`() {
        listOf<(UUID) -> Answer>(
            { send(HttpMethod.PATCH, ama, "/notifications/$it/read") },
            { send(HttpMethod.PATCH, ama, "/notifications/read-all") },
            { send(HttpMethod.PATCH, ama, "/notifications/read-all?groupId=${group.id}") },
            { send(HttpMethod.PATCH, ama, "/notifications/read-all?groupId=${group.id}&resourceId=$taxiId&type=COMMENT_ADDED") },
        ).forEachIndexed { i, markRead ->
            clear()
            group.said(esi, taxi, "One")
            val id = commentsOf(ama).single().id

            // What another comment does to the notification
            val answer =
                meanwhile(
                    change = {
                        it.run(
                            "UPDATE notifications SET body = 'Two', created_at = now() WHERE type = 'COMMENT_ADDED' AND user_id = ?",
                            ama.id,
                        )
                    },
                    request = { markRead(id) },
                )

            if (i == 0) {
                assertThat(answer.ok().json.read<Boolean>("$.read")).isFalse()
                assertThat(answer.json.read<String>("$.body")).isEqualTo("Two")
            } else {
                assertThat(answer.ok().json.read<Int>("$.updated")).isZero()
            }
            assertThat(commentsOf(ama).single().let { it.body to it.read }).isEqualTo("Two" to false)
            assertThat(markRead(id).ok().status).isEqualTo(200)
            assertThat(commentsOf(ama).single().read).isTrue()
        }
    }

    private data class Shown(
        val id: UUID,
        val title: String,
        val body: String?,
        val read: Boolean,
    )

    /** The person's notifications about comments, as the app shows them. */
    private fun commentsOf(person: TestUser): List<Shown> =
        send(HttpMethod.GET, person, "/notifications")
            .ok()
            .json
            .read<List<Map<String, Any?>>>("$.content[?(@.type == 'COMMENT_ADDED')]")
            .map { Shown(UUID.fromString(it["id"] as String), it["title"] as String, it["body"] as String?, it["read"] as Boolean) }

    private fun titles(person: TestUser) = commentsOf(person).map { it.title }

    private fun search(
        person: TestUser,
        text: String,
    ): List<String> = send(HttpMethod.GET, person, "/notifications?q=$text").ok().json.read("$.content[*].title")

    private fun unread(person: TestUser): Int =
        jdbcTemplate.queryForObject(
            "SELECT count(*) FROM notifications WHERE user_id = ? AND type = 'COMMENT_ADDED' AND NOT read",
            Int::class.java,
            person.id,
        )!!

    private fun unreadAbout(
        person: TestUser,
        resource: UUID,
    ): List<String?> =
        jdbcTemplate.queryForList(
            "SELECT type FROM notifications WHERE user_id = ? AND resource_id = ? AND NOT read ORDER BY type",
            String::class.java,
            person.id,
            resource,
        )

    private fun told(): List<TestUser> = listOf(ama, kofi, esi, yaw).filter { unread(it) > 0 }

    private fun read(
        person: TestUser,
        notification: UUID,
    ) = send(HttpMethod.PATCH, person, "/notifications/$notification/read").ok()

    private fun clear() = jdbcTemplate.update("DELETE FROM notifications WHERE group_id = ?", group.id)

    private fun Connection.run(
        sql: String,
        person: UUID,
    ) = prepareStatement(sql).use {
        it.setObject(1, person)
        assertThat(it.executeUpdate()).isEqualTo(1)
    }

    /** Makes [change] without committing it, starts [request], checks that it waits, then commits. */
    private fun meanwhile(
        change: (Connection) -> Unit,
        request: () -> Answer,
    ): Answer =
        dataSource.connection.use { connection ->
            connection.autoCommit = false
            try {
                change(connection)
                val answer = executor.submit(Callable { request() })
                Thread.sleep(500)
                assertThat(answer.isDone).`as`("the request waits").isFalse()
                connection.commit()
                answer.get(10, TimeUnit.SECONDS)
            } finally {
                connection.rollback()
                connection.autoCommit = true
            }
        }
}
