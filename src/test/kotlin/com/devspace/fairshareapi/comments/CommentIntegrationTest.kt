package com.devspace.fairshareapi.comments

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.groups.domain.MemberStatus
import com.devspace.fairshareapi.shared.countQueries
import jakarta.persistence.EntityManagerFactory
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpMethod
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID

/** Who can read, add and delete comments, what stays of a deleted one, and that none of it touches the money. */
class CommentIntegrationTest : CommentTestBase() {
    @Autowired
    private lateinit var entityManagerFactory: EntityManagerFactory

    // Ama is the admin. Kofi paid for a taxi with Esi, who sent him a payment
    private lateinit var ama: TestUser
    private lateinit var kofi: TestUser
    private lateinit var esi: TestUser
    private lateinit var outsider: TestUser
    private lateinit var group: Group
    private lateinit var taxiId: UUID
    private lateinit var taxi: String
    private lateinit var paid: String
    private val both get() = listOf(taxi, paid)

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        kofi = createUser("Kofi")
        esi = createUser("Esi")
        outsider = createUser("Yaw")
        group = newGroup(ama, kofi, esi)
        taxiId = group.add(kofi, listOf(kofi to 9000L), listOf(ama to 3000L, kofi to 3000L, esi to 3000L))
        taxi = expense(taxiId)
        paid = payment(group.sendPayment(esi, kofi, 1000))
    }

    @Test
    fun `every active member reads and adds, also on a payment between two others`() {
        both.forEach { on ->
            val id = group.said(ama, on, "  Was this the one\nfrom the airport? ")
            group.said(esi, on, "No")

            val list = group.comments(kofi, on).ok().json
            assertThat(list.read<List<String>>("$.content[*].text")).containsExactly("No", "Was this the one\nfrom the airport?")
            assertThat(list.read<List<String>>("$.content[*].author.displayName")).containsExactly("Esi", "Ama")
            assertThat(list.read<String>("$.content[1].id")).isEqualTo(id.toString())
            assertThat(list.read<String?>("$.content[1].deletion")).isNull()
            assertThat(Instant.parse(list.read("$.content[1].createdAt"))).isBefore(Instant.now())

            assertThat(canDelete(kofi, on)).containsExactly(false, false)
            assertThat(canDelete(esi, on)).containsExactly(true, false)
            assertThat(canDelete(ama, on)).containsExactly(true, true)
        }
    }

    @Test
    fun `nobody else reads, adds or deletes`() {
        both.forEach { on ->
            val comment = group.said(esi, on, "Hello")
            group.setStatus(esi, MemberStatus.LEFT)
            listOf(esi, outsider).forEach {
                group.comments(it, on).refused(403, "ACCESS_DENIED")
                group.comment(it, on, "Hi").refused(403, "ACCESS_DENIED")
                group.deleteComment(it, on, comment).refused(403, "ACCESS_DENIED")
            }
            group.setStatus(esi, MemberStatus.ACTIVE)
        }
    }

    @Test
    fun `a comment is only found where it is`() {
        val comment = group.said(ama, taxi, "Hello")
        val other = newGroup(ama)

        group.comments(ama, expense(UUID.randomUUID())).refused(404, "EXPENSE_NOT_FOUND")
        group.comment(ama, payment(UUID.randomUUID()), "Hi").refused(404, "SETTLEMENT_NOT_FOUND")
        both.forEach { on ->
            val code = if (on == taxi) "EXPENSE_NOT_FOUND" else "SETTLEMENT_NOT_FOUND"
            other.comments(ama, on).refused(404, code)
            other.comment(ama, on, "Hi").refused(404, code)
            other.deleteComment(ama, on, comment).refused(404, code)
        }
        group.deleteComment(ama, paid, comment).refused(404, "COMMENT_NOT_FOUND")
        group.deleteComment(ama, taxi, UUID.randomUUID()).refused(404, "COMMENT_NOT_FOUND")
    }

    @Test
    fun `the text has 1 to 500 characters once trimmed, and no control characters`() {
        group.comment(ama, taxi, " " + "é".repeat(500) + "\n").ok()
        listOf("", " \n ", "\u00a0", "a".repeat(501), "a\u0000b", "a\u001bb").forEach {
            group.comment(ama, taxi, it).refused(400, "VALIDATION_ERROR")
        }
        send(HttpMethod.POST, ama, "/groups/${group.id}/$taxi/comments", "{}").refused(400, "VALIDATION_ERROR")
        assertThat(count(ama, taxi)).isEqualTo(1)
    }

    @Test
    fun `pages hold 20, newest first, in a stable order for the same moment`() {
        val at = Timestamp.from(Instant.parse("2026-12-27T18:40:00Z"))
        repeat(25) {
            jdbcTemplate.update(
                "INSERT INTO comments (id, expense_id, author_id, text, created_at) VALUES (?, ?, ?, ?, ?)",
                UUID.randomUUID(),
                taxiId,
                ama.id,
                "Comment $it",
                at,
            )
        }

        val pages = listOf(0, 1).map { group.comments(ama, taxi, "?page=$it").ok().json }
        assertThat(pages.map { it.read<Int>("$.content.length()") }).containsExactly(20, 5)
        val ids = pages.flatMap { it.read<List<String>>("$.content[*].id") }
        assertThat(ids).hasSize(25).doesNotHaveDuplicates().isSortedAccordingTo(Comparator.reverseOrder())
        assertThat(
            group
                .comments(ama, taxi, "?size=1000")
                .ok()
                .json
                .read<Int>("$.page.size"),
        ).isEqualTo(50)
        group.comments(ama, taxi, "?sort=text").refused(400, "INVALID_SORT")
    }

    @Test
    fun `a repeated request adds one comment, and never brings back a deleted one`() {
        both.forEach { on ->
            val key = UUID.randomUUID()
            val first = group.comment(ama, on, "Only once", key).ok()
            val again = group.comment(ama, on, "Only once", key).ok()

            assertThat(first.replayed to again.replayed).isEqualTo(false to true)
            assertThat(again.body).isEqualTo(first.body)
            assertThat(count(ama, on)).isEqualTo(1)
            group.comment(ama, on, "Something else", key).refused(422, "IDEMPOTENCY_KEY_REUSED")

            group.deleteComment(ama, on, UUID.fromString(first.json.read("$.id"))).ok()
            assertThat(
                group
                    .comment(ama, on, "Only once", key)
                    .ok()
                    .json
                    .read<String?>("$.text"),
            ).isNull()
            assertThat(count(ama, on)).isZero()
        }
    }

    @Test
    fun `on a deleted expense comments can be read and deleted, not added`() {
        val comment = group.said(esi, taxi, "Hello")
        send(HttpMethod.DELETE, kofi, "/groups/${group.id}/$taxi").ok()

        assertThat(
            group
                .comments(kofi, taxi)
                .ok()
                .json
                .read<List<String>>("$.content[*].text"),
        ).containsExactly("Hello")
        assertThat(details(kofi, taxi)).isEqualTo(1 to false)
        group.comment(esi, taxi, "Again").refused(404, "EXPENSE_NOT_FOUND")
        group.deleteComment(esi, taxi, comment).ok()
        assertThat(details(kofi, taxi)).isEqualTo(0 to false)
    }

    @Test
    fun `in an archived group comments can be read and deleted, not added`() {
        val comments = both.associateWith { on -> listOf(kofi, esi).map { group.said(it, on, "Hello") } }
        assertThat(both.map { details(esi, it) }).containsOnly(2 to true)
        group.archive()

        comments.forEach { (on, ids) ->
            assertThat(details(esi, on)).isEqualTo(2 to false)
            group.comments(kofi, on).ok()
            group.comment(kofi, on, "Again").refused(400, "ARCHIVED_GROUP")
            group.deleteComment(kofi, on, ids[0]).ok()
            group.deleteComment(ama, on, ids[1]).ok()
        }
    }

    @Test
    fun `a cancelled payment can still be commented on`() {
        send(HttpMethod.POST, esi, "/groups/${group.id}/$paid/cancel").ok()

        assertThat(details(ama, paid)).isEqualTo(0 to true)
        group.said(kofi, paid, "What happened?")
        assertThat(details(ama, paid)).isEqualTo(1 to true)
    }

    @Test
    fun `an author deletes their own and an admin anyone's, once, and a trace stays`() {
        both.forEach { on ->
            val byEsi = group.said(esi, on, "Mine")
            val removed = group.said(kofi, on, "Theirs")

            group.deleteComment(kofi, on, byEsi).refused(403, "ACCESS_DENIED")
            repeat(2) { group.deleteComment(esi, on, byEsi).ok() }
            repeat(2) { group.deleteComment(ama, on, removed).ok() }
            // Its author can't turn it into their own deletion
            group.deleteComment(kofi, on, removed).ok()
            group.deleteComment(kofi, on, byEsi).refused(403, "ACCESS_DENIED")

            val list = group.comments(esi, on).ok()
            assertThat(list.json.read<List<String?>>("$.content[*].text")).containsExactly(null, null)
            assertThat(list.json.read<List<String>>("$.content[*].deletion")).containsExactly("BY_ADMIN", "BY_AUTHOR")
            assertThat(list.json.read<List<String>>("$.content[*].author.displayName")).containsExactly("Kofi", "Esi")
            assertThat(list.body).doesNotContain("Ama", ama.id.toString())
            assertThat(canDelete(ama, on)).containsExactly(false, false)
            assertThat(details(ama, on).first).isZero()
        }
    }

    @Test
    fun `deleted text is nowhere in the database`() {
        val secrets =
            both.flatMap { on ->
                listOf(false, true).map { read ->
                    val secret = "secret-${UUID.randomUUID()}"
                    val key = UUID.randomUUID()
                    val comment =
                        UUID.fromString(
                            group
                                .comment(esi, on, secret, key)
                                .ok()
                                .json
                                .read("$.id"),
                        )
                    // Only where it belongs, and in the notifications about it
                    assertThat(tablesWith(secret)).containsExactlyInAnyOrder("comments", "notifications")
                    if (read) send(HttpMethod.PATCH, kofi, "/notifications/read-all").ok()
                    group.deleteComment(if (read) ama else esi, on, comment).ok()
                    secret
                }
            }
        secrets.forEach { assertThat(tablesWith(it)).isEmpty() }
    }

    @Test
    fun `deleting an account deletes the text of its comments, also in a group the person left`() {
        val left = newGroup(ama, kofi, outsider)
        val dinner = expense(left.add(ama, listOf(ama to 100L), listOf(ama to 100L)))
        val here = newGroup(ama, outsider)
        val lunch = expense(here.add(ama, listOf(ama to 100L), listOf(ama to 100L)))
        val secret = "secret-${UUID.randomUUID()}"
        left.said(outsider, dinner, secret)
        left.leave(outsider).ok()
        here.said(outsider, lunch, secret)

        send(HttpMethod.DELETE, outsider, "/account").ok()

        assertThat(tablesWith(secret)).isEmpty()
        listOf(left to dinner, here to lunch).forEach { (group, on) ->
            val list = group.comments(ama, on).ok().json
            assertThat(list.read<String>("$.content[0].author.displayName")).isEqualTo("Deleted user")
            assertThat(list.read<String>("$.content[0].deletion")).isEqualTo("BY_AUTHOR")
            assertThat(notificationsAbout(on)).isZero()
        }
    }

    @Test
    fun `a comment changes no balance, no objection, no version and nothing in the activity`() {
        group.objectTo(esi, taxiId).ok()
        val expenseBefore = row("expenses", taxiId)
        val paymentBefore = row("settlements", UUID.fromString(paid.substringAfter('/')))
        val objectionBefore = row("expense_objections", objectionOf(esi, taxiId))
        val balances = group.balances()
        val version = group.details(kofi, taxiId).read<Int>("$.version").toLong()
        val activity = activity()

        both.forEach { on -> group.deleteComment(ama, on, group.said(esi, on, "Hello")).ok() }
        group.said(ama, taxi, "Hello")

        assertThat(row("expenses", taxiId)).isEqualTo(expenseBefore)
        assertThat(row("settlements", UUID.fromString(paid.substringAfter('/')))).isEqualTo(paymentBefore)
        assertThat(row("expense_objections", objectionOf(esi, taxiId))).isEqualTo(objectionBefore)
        assertThat(group.balances()).isEqualTo(balances)
        assertThat(activity()).isEqualTo(activity)
        // Someone who opened the expense before the comments can still save it
        val shares = listOf(ama to 3000L, kofi to 3000L, esi to 3000L)
        group.edit(kofi, taxiId, expenseBody(listOf(kofi to 9000L), shares, title = "Taxi", version = version)).ok()
    }

    @Test
    fun `lists have the counts, with the same number of queries however many there are`() {
        val lists = listOf("expenses", "settlements")

        fun counts(list: String) =
            send(HttpMethod.GET, ama, "/groups/${group.id}/$list").ok().json.read<List<Int>>("$.content[*].commentCount")

        fun queries() = lists.map { entityManagerFactory.countQueries { counts(it) } }
        counts("expenses")
        val before = queries()

        val more = List(3) { expense(group.add(kofi, listOf(kofi to 100L), listOf(kofi to 100L))) }
        (both + more).forEach { on -> listOf(ama, kofi, esi).forEach { group.said(it, on, "Hello") } }
        group.deleteComment(ama, taxi, group.said(ama, taxi, "Oops")).ok()

        assertThat(counts("expenses")).containsExactly(3, 3, 3, 3)
        assertThat(counts("settlements")).containsExactly(3)
        assertThat(queries()).isEqualTo(before)

        fun listing() = entityManagerFactory.countQueries { group.comments(ama, taxi).ok() }
        val few = listing()
        repeat(5) { group.said(kofi, taxi, "More") }
        assertThat(listing()).isEqualTo(few)
    }

    @Test
    fun `what was said is in no log`() {
        val secret = "secret-${UUID.randomUUID()}"
        val root = LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME) as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        root.addAppender(appender)
        try {
            group.deleteComment(ama, taxi, group.said(ama, taxi, secret)).ok()
            group.comment(ama, taxi, secret + "\u0000").refused(400, "VALIDATION_ERROR")
            group.comment(outsider, taxi, secret).refused(403, "ACCESS_DENIED")
        } finally {
            root.detachAppender(appender)
        }
        assertThat(appender.list.filter { it.level.isGreaterOrEqual(Level.INFO) }).isNotEmpty()
        assertThat(appender.list.map { it.formattedMessage + it.throwableProxy?.message }).noneMatch { secret in it }
    }

    private fun canDelete(
        by: TestUser,
        on: String,
    ): List<Boolean> =
        group
            .comments(by, on)
            .ok()
            .json
            .read("$.content[*].canDelete")

    /** The number of comments and whether the caller can add one, from the details. */
    private fun details(
        by: TestUser,
        on: String,
    ): Pair<Int, Boolean> {
        val json = send(HttpMethod.GET, by, "/groups/${group.id}/$on").ok().json
        return json.read<Int>("$.commentCount") to json.read("$.canComment")
    }

    private fun count(
        by: TestUser,
        on: String,
    ) = details(by, on).first

    private fun row(
        table: String,
        id: UUID,
    ) = jdbcTemplate.queryForMap("SELECT * FROM $table WHERE id = ?", id)

    private fun activity() = jdbcTemplate.queryForObject("SELECT count(*) FROM audit_logs WHERE group_id = ?", Long::class.java, group.id)

    private fun notificationsAbout(on: String) =
        jdbcTemplate.queryForObject(
            "SELECT count(*) FROM notifications WHERE type = 'COMMENT_ADDED' AND resource_id = ?",
            Long::class.java,
            UUID.fromString(on.substringAfter('/')),
        )!!
}
