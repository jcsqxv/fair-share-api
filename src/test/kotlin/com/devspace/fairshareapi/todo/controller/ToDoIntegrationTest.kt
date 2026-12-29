package com.devspace.fairshareapi.todo.controller

import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.shared.countQueries
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import com.jayway.jsonpath.JsonPath
import jakarta.persistence.EntityManagerFactory
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

/** What is waiting for someone, across their groups: payments to check, disputed payments and requests to join. */
class ToDoIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    @Autowired
    private lateinit var entityManagerFactory: EntityManagerFactory

    // Ama is the admin; Kofi and Yaw are members; Esi isn't in the group
    private lateinit var ama: TestUser
    private lateinit var kofi: TestUser
    private lateinit var yaw: TestUser
    private lateinit var esi: TestUser
    private lateinit var group: Group
    private val groups = mutableListOf<Group>()

    private val today = LocalDate.now(ZoneOffset.UTC)

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        kofi = createUser("Kofi")
        yaw = createUser("Yaw")
        esi = createUser("Esi")
        group = newGroup()
    }

    /** Other suites' cleanup knows nothing of settlements, so this test removes its own rows. */
    @AfterEach
    fun tearDown() {
        transactionTemplate.executeWithoutResult {
            groups.forEach {
                jdbcTemplate.update("DELETE FROM settlements WHERE group_id = ?", it.id)
                jdbcTemplate.update("DELETE FROM expenses WHERE group_id = ?", it.id)
                jdbcTemplate.update("DELETE FROM group_join_requests WHERE group_id = ?", it.id)
            }
        }
    }

    @Test
    fun `someone with nothing waiting gets an empty list`() {
        assertThat(toDo(ama)).isEmpty()
        assertThat(toDo(esi)).isEmpty()
    }

    @Test
    fun `it needs a signed-in person`() {
        mockMvc.get("/api/v1/account/to-do").andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `a pending payment waits for its recipient until it is confirmed`() {
        lend(ama, kofi, 300)
        val payment = pay(kofi, ama, 300)

        val entry = toDo(ama).single()
        assertThat(entry).isEqualTo(
            mapOf(
                "type" to "SETTLEMENT_TO_CONFIRM",
                "groupId" to group.id.toString(),
                "groupName" to group.name,
                "person" to person(kofi),
                "amount" to 300,
                "currency" to "USD",
                "resourceId" to payment.toString(),
                "happenedAt" to entry["happenedAt"],
            ),
        )
        assertThat(entry["happenedAt"]).isEqualTo(settlement(payment)["createdAt"])
        assertThat(toDo(kofi)).isEmpty()
        assertThat(toDo(yaw)).isEmpty()

        answer(ama, payment, "confirm")
        assertThat(toDo(ama)).isEmpty()
        assertThat(toDo(kofi)).isEmpty()
    }

    @Test
    fun `a payment the payer cancels stops waiting`() {
        lend(ama, kofi, 300)
        val payment = pay(kofi, ama, 300)

        answer(kofi, payment, "cancel")

        assertThat(toDo(ama)).isEmpty()
        assertThat(toDo(kofi)).isEmpty()
    }

    @Test
    fun `a disputed payment waits for its payer instead`() {
        lend(ama, kofi, 300)
        val payment = pay(kofi, ama, 300)
        dispute(ama, payment)

        assertThat(toDo(ama)).isEmpty()
        val entry = toDo(kofi).single()
        assertThat(entry)
            .containsEntry("type", "SETTLEMENT_DISPUTED")
            .containsEntry("person", person(ama))
            .containsEntry("amount", 300)
            .containsEntry("currency", "USD")
            .containsEntry("resourceId", payment.toString())
            .containsEntry("happenedAt", settlement(payment)["resolvedAt"])
    }

    @Test
    fun `a new payment replaces a disputed one, also when the payer cancels it, and new proof waits for the recipient`() {
        lend(ama, kofi, 300)
        val disputed = pay(kofi, ama, 300)
        dispute(ama, disputed)

        val again = pay(kofi, ama, 100)
        assertThat(toDo(kofi)).isEmpty()

        answer(kofi, again, "cancel")
        assertThat(toDo(kofi)).isEmpty()

        val third = pay(kofi, ama, 100)
        dispute(ama, third)
        assertThat(idsIn(toDo(kofi))).containsExactly(third.toString())

        val sent =
            mockMvc
                .post("/api/v1/groups/${group.id}/settlements/$third/proof") {
                    header("Authorization", kofi.bearer)
                    contentType = MediaType.APPLICATION_JSON
                    content = """{"proofReference": "MOMO-124"}"""
                }.andExpect { status { isOk() } }
                .andReturn()
                .response.contentAsString
        assertThat(toDo(kofi)).isEmpty()
        val entry = toDo(ama).single()
        assertThat(entry["resourceId"]).isEqualTo(third.toString())
        assertThat(entry["happenedAt"] as String).isGreaterThan(JsonPath.read(sent, "$.createdAt"))
    }

    @Test
    fun `a disputed payment stops waiting once there is nothing left to pay`() {
        lend(ama, kofi, 300)
        dispute(ama, pay(kofi, ama, 300))
        assertThat(toDo(kofi)).hasSize(1)

        lend(kofi, ama, 300)

        assertThat(toDo(kofi)).isEmpty()
    }

    @Test
    fun `a disputed payment stops waiting once the recipient has nothing left to receive`() {
        lend(ama, kofi, 300)
        dispute(ama, pay(kofi, ama, 300))

        // Kofi still owes the group, but now owes it to Yaw
        lend(yaw, ama, 300)

        assertThat(toDo(kofi)).isEmpty()
    }

    @Test
    fun `a disputed payment doesn't wait while a payment to someone else covers the debt`() {
        lend(ama, kofi, 300)
        lend(yaw, kofi, 300)
        dispute(ama, pay(kofi, ama, 300))
        assertThat(toDo(kofi)).hasSize(1)

        pay(kofi, yaw, 300)
        assertThat(toDo(kofi)).hasSize(1)
        lend(kofi, ama, 100)
        lend(kofi, yaw, 200)

        assertThat(toDo(kofi)).isEmpty()
    }

    @Test
    fun `a disputed payment counts between two people with no direct debt`() {
        // Kofi owes Yaw and Yaw owes Ama, so the short plan is for Kofi to pay Ama
        lend(yaw, kofi, 300)
        lend(ama, yaw, 300)
        val payment = pay(kofi, ama, 300)

        dispute(ama, payment)

        assertThat(idsIn(toDo(kofi))).containsExactly(payment.toString())
    }

    @Test
    fun `a request to join waits for every admin until one answers`() {
        makeAdmin(kofi)
        val request = askToJoin(esi)

        val entry = toDo(ama).single()
        assertThat(entry).isEqualTo(
            mapOf(
                "type" to "JOIN_REQUEST",
                "groupId" to group.id.toString(),
                "groupName" to group.name,
                "person" to person(esi),
                "amount" to null,
                "currency" to null,
                "resourceId" to request.toString(),
                "happenedAt" to entry["happenedAt"],
            ),
        )
        assertThat(idsIn(toDo(kofi))).containsExactly(request.toString())
        assertThat(toDo(yaw)).isEmpty()
        assertThat(toDo(esi)).isEmpty()

        decide(ama, request, "approve")
        assertThat(toDo(ama)).isEmpty()
        assertThat(toDo(kofi)).isEmpty()
    }

    @Test
    fun `a request to join that is refused or withdrawn stops waiting`() {
        decide(ama, askToJoin(esi), "reject")
        assertThat(toDo(ama)).isEmpty()

        val second = askToJoin(esi)
        assertThat(toDo(ama)).hasSize(1)
        mockMvc
            .post("/api/v1/account/join-requests/$second/cancel") { header("Authorization", esi.bearer) }
            .andExpect { status { isOk() } }
        assertThat(toDo(ama)).isEmpty()
    }

    @Test
    fun `someone who is no longer an admin doesn't see requests to join`() {
        makeAdmin(kofi)
        askToJoin(esi)
        assertThat(toDo(ama)).hasSize(1)

        jdbcTemplate.update("UPDATE group_members SET role = 'MEMBER' WHERE group_id = ? AND user_id = ?", group.id, ama.id)

        assertThat(toDo(ama)).isEmpty()
    }

    @Test
    fun `archived groups and groups the person has left don't count`() {
        lend(ama, kofi, 300)
        pay(kofi, ama, 300)
        askToJoin(esi)
        assertThat(toDo(ama)).hasSize(2)

        jdbcTemplate.update("UPDATE groups SET status = 'ARCHIVED' WHERE id = ?", group.id)
        assertThat(toDo(ama)).isEmpty()

        jdbcTemplate.update("UPDATE groups SET status = 'ACTIVE' WHERE id = ?", group.id)
        jdbcTemplate.update(
            "UPDATE group_members SET status = 'LEFT', left_at = joined_at WHERE group_id = ? AND user_id = ?",
            group.id,
            ama.id,
        )
        assertThat(toDo(ama)).isEmpty()
    }

    @Test
    fun `everything from every group is in one list, newest first`() {
        val other = newGroup()
        lend(ama, kofi, 300)
        val toConfirm = pay(kofi, ama, 100)
        lend(kofi, ama, 500, other)
        val disputed = pay(ama, kofi, 200, other)
        val request = askToJoin(esi, other)
        dispute(kofi, disputed, other)
        at("settlements", "created_at", toConfirm, 3)
        at("settlements", "resolved_at", disputed, 1)
        at("group_join_requests", "created_at", request, 2)

        val entries = toDo(ama)

        assertThat(idsIn(entries)).containsExactly(disputed.toString(), request.toString(), toConfirm.toString())
        assertThat(entries.map { it["groupId"] })
            .containsExactly(other.id.toString(), other.id.toString(), group.id.toString())
    }

    @Test
    fun `the list stops at the newest 100`() {
        val ids = List(101) { askToJoin(createUser("Guest$it")) }
        ids.forEachIndexed { minutes, id -> at("group_join_requests", "created_at", id, minutes + 1) }

        val entries = toDo(ama)

        assertThat(idsIn(entries)).isEqualTo(ids.take(100).map { it.toString() })
    }

    @Test
    fun `the number of queries doesn't grow with groups or entries`() {
        disputeInNewGroup()
        val withOne = queries(kofi)

        repeat(3) { disputeInNewGroup() }

        assertThat(toDo(kofi)).hasSize(4)
        assertThat(queries(kofi)).isEqualTo(withOne)
        // The two lists and the balances; who is asking is remembered from the requests before
        assertThat(withOne).isEqualTo(3)
    }

    private fun disputeInNewGroup() {
        val of = newGroup()
        lend(ama, kofi, 300, of)
        dispute(ama, pay(kofi, ama, 300, of), of)
    }

    private fun newGroup(): Group = createGroup(ama, kofi, yaw).also { groups += it }

    private fun toDo(caller: TestUser): List<Map<String, Any?>> =
        JsonPath.read(
            mockMvc
                .get("/api/v1/account/to-do") { header("Authorization", caller.bearer) }
                .andExpect { status { isOk() } }
                .andReturn()
                .response.contentAsString,
            "$",
        )

    private fun idsIn(entries: List<Map<String, Any?>>) = entries.map { it["resourceId"] }

    private fun person(user: TestUser) = mapOf("id" to user.id.toString(), "displayName" to user.user.displayName, "avatarUrl" to null)

    /** [from] pays [amount] for something only [to] shares, so [to] owes it. */
    private fun lend(
        from: TestUser,
        to: TestUser,
        amount: Int,
        of: Group = group,
    ) {
        mockMvc
            .post("/api/v1/groups/${of.id}/expenses") {
                header("Authorization", ama.bearer)
                contentType = MediaType.APPLICATION_JSON
                content =
                    """
                    {"title": "Dinner", "amount": $amount, "expenseDate": "$today", "payers": [{"userId":"${from.id}"}],
                     "splitType": "EXACT", "splits": [{"userId":"${to.id}","amount":$amount}]}
                    """.trimIndent()
            }.andExpect { status { isCreated() } }
    }

    private fun pay(
        from: TestUser,
        to: TestUser,
        amount: Int,
        of: Group = group,
    ): UUID {
        val json =
            mockMvc
                .post("/api/v1/groups/${of.id}/settlements") {
                    header("Authorization", from.bearer)
                    contentType = MediaType.APPLICATION_JSON
                    content = """{"recipientId": "${to.id}", "amount": $amount, "proofReference": "MOMO-123"}"""
                }.andExpect { status { isCreated() } }
                .andReturn()
                .response.contentAsString
        return UUID.fromString(JsonPath.read(json, "$.id"))
    }

    private fun answer(
        caller: TestUser,
        payment: UUID,
        action: String,
    ) {
        mockMvc
            .post("/api/v1/groups/${group.id}/settlements/$payment/$action") { header("Authorization", caller.bearer) }
            .andExpect { status { isOk() } }
    }

    private fun dispute(
        caller: TestUser,
        payment: UUID,
        of: Group = group,
    ) {
        mockMvc
            .post("/api/v1/groups/${of.id}/settlements/$payment/dispute") {
                header("Authorization", caller.bearer)
                contentType = MediaType.APPLICATION_JSON
                content = """{"reason": "It never arrived"}"""
            }.andExpect { status { isOk() } }
    }

    private fun settlement(id: UUID): Map<String, Any?> =
        JsonPath.read(
            mockMvc
                .get("/api/v1/groups/${group.id}/settlements/$id") { header("Authorization", ama.bearer) }
                .andReturn()
                .response.contentAsString,
            "$",
        )

    private fun makeAdmin(member: TestUser) {
        jdbcTemplate.update("UPDATE group_members SET role = 'ADMIN' WHERE group_id = ? AND user_id = ?", group.id, member.id)
    }

    private fun askToJoin(
        person: TestUser,
        to: Group = group,
    ): UUID {
        val id = UUID.randomUUID()
        jdbcTemplate.update(
            "INSERT INTO group_join_requests (id, group_id, user_id, status) VALUES (?, ?, ?, 'PENDING')",
            id,
            to.id,
            person.id,
        )
        return id
    }

    private fun decide(
        admin: TestUser,
        request: UUID,
        decision: String,
    ) {
        mockMvc
            .post("/api/v1/groups/${group.id}/join-requests/$request/$decision") { header("Authorization", admin.bearer) }
            .andExpect { status { is2xxSuccessful() } }
    }

    private fun at(
        table: String,
        column: String,
        id: UUID,
        minutesAgo: Int,
    ) {
        jdbcTemplate.update(
            "UPDATE $table SET $column = ?::timestamptz WHERE id = ?",
            Instant.now().minusSeconds(minutesAgo * 60L).toString(),
            id,
        )
    }

    private fun queries(caller: TestUser): Long = entityManagerFactory.countQueries { toDo(caller) }
}
