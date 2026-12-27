package com.devspace.fairshareapi.groups.controller

import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import com.jayway.jsonpath.JsonPath
import jakarta.persistence.EntityManagerFactory
import org.assertj.core.api.Assertions.assertThat
import org.hibernate.SessionFactory
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

/** The caller's balance in each group of the list, which is paged by most recent activity. */
class GroupListIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    @Autowired
    private lateinit var entityManagerFactory: EntityManagerFactory

    private lateinit var ama: TestUser
    private lateinit var kofi: TestUser
    private lateinit var yaw: TestUser
    private val groups = mutableListOf<Group>()

    private val today = LocalDate.now(ZoneOffset.UTC)

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        kofi = createUser("Kofi")
        yaw = createUser("Yaw")
    }

    /** Other suites' cleanup knows nothing of settlements or soft-deleted expenses, so this test removes its own rows. */
    @AfterEach
    fun tearDown() {
        transactionTemplate.executeWithoutResult {
            groups.forEach {
                jdbcTemplate.update("DELETE FROM settlements WHERE group_id = ?", it.id)
                jdbcTemplate.update("DELETE FROM expenses WHERE group_id = ?", it.id)
            }
        }
    }

    @Test
    fun `each group shows the caller's own balance`() {
        val owed = group("Owed", kofi, yaw)
        val owing = group("Owing", kofi)
        val quiet = group("Quiet", kofi)
        // Ama is owed 600 for dinner; a deleted expense and a pending settlement don't count
        addExpense(owed, paidBy = ama, shares = listOf(ama to 300, kofi to 300, yaw to 300))
        deleteExpense(owed, addExpense(owed, paidBy = ama, shares = listOf(kofi to 5000)))
        addSettlement(owed, from = yaw, to = ama, amount = 50, status = "PENDING")
        // Ama owes Kofi 400, less the 150 she has paid back
        addExpense(owing, paidBy = kofi, shares = listOf(ama to 400, kofi to 400))
        addSettlement(owing, from = ama, to = kofi, amount = 150, status = "CONFIRMED")

        val json = listJson(ama)

        assertThat(balanceIn(json, owed)).isEqualTo(600)
        assertThat(balanceIn(json, owing)).isEqualTo(-250)
        assertThat(balanceIn(json, quiet)).isEqualTo(0)
        assertThat(balanceIn(listJson(kofi), owing)).isEqualTo(250)
    }

    @Test
    fun `groups with the latest activity come first`() {
        val older = group("Older", kofi)
        val newer = group("Newer", kofi)
        val expenseId = addExpense(older, paidBy = ama, shares = listOf(ama to 100, kofi to 100))
        age(older, days = 3)
        age(newer, days = 2)

        assertThat(namesIn(listJson(ama))).containsExactly("Newer", "Older")

        editExpense(older, expenseId, paidBy = ama, shares = listOf(ama to 150, kofi to 150))
        assertThat(namesIn(listJson(ama))).containsExactly("Older", "Newer")

        age(older, days = 3)
        addExpense(newer, paidBy = kofi, shares = listOf(ama to 100))
        val json = listJson(ama)
        assertThat(namesIn(json)).containsExactly("Newer", "Older")
        assertThat(JsonPath.read<String>(json, "$.content[0].lastActivityAt")).isNotBlank()
    }

    @Test
    fun `the list is paged`() {
        repeat(3) { group("Group $it", kofi) }

        list(ama, "?page=0&size=2").andExpect {
            status { isOk() }
            jsonPath("$.content.length()") { value(2) }
            jsonPath("$.page.size") { value(2) }
            jsonPath("$.page.totalElements") { value(3) }
            jsonPath("$.page.totalPages") { value(2) }
        }
        list(ama, "?page=1&size=2").andExpect { jsonPath("$.content.length()") { value(1) } }
        list(ama, "?size=500").andExpect { jsonPath("$.page.size") { value(100) } }
        list(ama, "").andExpect { jsonPath("$.page.size") { value(20) } }
    }

    @Test
    fun `each group names who created it, even after they left or deleted their account`() {
        val leaver = createUser("Efua")
        val deleted = createUser("Kwame")
        group("Mine", kofi)
        mapOf("Left" to leaver, "Deleted" to deleted).forEach { (name, creator) ->
            val group = createGroup(creator, ama)
            jdbcTemplate.update("UPDATE groups SET name = ? WHERE id = ?", name, group.id)
            jdbcTemplate.update("UPDATE group_members SET role = 'ADMIN' WHERE group_id = ? AND user_id = ?", group.id, ama.id)
            groups += group
            mockMvc
                .post("/api/v1/groups/${group.id}/leave") { header("Authorization", creator.bearer) }
                .andExpect { status { isNoContent() } }
        }
        mockMvc
            .delete("/api/v1/account") { header("Authorization", deleted.bearer) }
            .andExpect { status { is2xxSuccessful() } }

        val json = listJson(ama)

        fun creator(name: String) = JsonPath.read<List<Map<String, Any?>>>(json, "$.content[?(@.name == '$name')].createdBy").single()
        assertThat(creator("Mine")).containsEntry("id", ama.id.toString()).containsEntry("displayName", "Ama").containsKey("avatarUrl")
        assertThat(creator("Left")).containsEntry("id", leaver.id.toString()).containsEntry("displayName", "Efua")
        assertThat(creator("Deleted")).containsEntry("displayName", "Deleted user")
    }

    @Test
    fun `the creator's picture is their own upload, or else the one from their sign-in`() {
        group("Only", kofi)
        jdbcTemplate.update("UPDATE users SET provider_avatar_url = 'https://pictures.example/ama.png' WHERE id = ?", ama.id)
        assertThat(JsonPath.read<String>(listJson(kofi), "$.content[0].createdBy.avatarUrl")).isEqualTo("https://pictures.example/ama.png")

        jdbcTemplate.update("UPDATE users SET avatar_key = 'avatars/ama.png' WHERE id = ?", ama.id)
        assertThat(JsonPath.read<String>(listJson(kofi), "$.content[0].createdBy.avatarUrl"))
            .contains("avatars/ama.png")
            .contains("X-Amz-Signature")
    }

    @Test
    fun `the order can't be changed`() {
        group("Only", kofi)

        list(ama, "?sort=name,asc").andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("INVALID_SORT") }
        }
    }

    @Test
    fun `the number of queries doesn't grow with the number of groups`() {
        repeat(2) { addExpense(group("Few $it", kofi), paidBy = ama, shares = listOf(kofi to 100)) }
        val withTwo = queriesToList(ama)

        repeat(4) { addExpense(group("More $it", kofi), paidBy = ama, shares = listOf(kofi to 100)) }
        val withSix = queriesToList(ama)

        assertThat(namesIn(listJson(ama))).hasSize(6)
        assertThat(withSix).isEqualTo(withTwo)
    }

    @Test
    fun `groups the caller has left are not listed`() {
        group("Stayed", kofi)
        val left = group("Left", kofi)
        jdbcTemplate.update(
            "UPDATE group_members SET status = 'LEFT', left_at = joined_at WHERE group_id = ? AND user_id = ?",
            left.id,
            ama.id,
        )

        assertThat(namesIn(listJson(ama))).containsExactly("Stayed")
    }

    @Test
    fun `the group detail still has no balance`() {
        val group = group("Detail", kofi)
        addExpense(group, paidBy = ama, shares = listOf(kofi to 100))

        mockMvc.get("/api/v1/groups/${group.id}") { header("Authorization", ama.bearer) }.andExpect {
            status { isOk() }
            jsonPath("$.yourBalance") { doesNotExist() }
        }
    }

    private fun group(
        name: String,
        vararg members: TestUser,
    ): Group {
        val group = createGroup(ama, *members)
        jdbcTemplate.update("UPDATE groups SET name = ? WHERE id = ?", name, group.id)
        groups += group
        return group
    }

    /** Moves everything in the group back in time, so only what happens next counts as recent. */
    private fun age(
        group: Group,
        days: Int,
    ) {
        transactionTemplate.executeWithoutResult {
            val interval = "interval '$days days'"
            jdbcTemplate.update("UPDATE groups SET updated_at = now() - $interval WHERE id = ?", group.id)
            jdbcTemplate.update("UPDATE group_members SET joined_at = now() - $interval WHERE group_id = ?", group.id)
            jdbcTemplate.update("UPDATE expenses SET updated_at = now() - $interval WHERE group_id = ?", group.id)
        }
    }

    private fun list(
        caller: TestUser,
        query: String,
    ): ResultActionsDsl = mockMvc.get("/api/v1/groups$query") { header("Authorization", caller.bearer) }

    private fun listJson(caller: TestUser): String = json(caller, "size" to "100")

    /** Values are sent as they are, special characters included. */
    private fun find(
        caller: TestUser,
        vararg query: Pair<String, String>,
    ): ResultActionsDsl =
        mockMvc.get("/api/v1/groups") {
            header("Authorization", caller.bearer)
            query.forEach { (name, value) -> param(name, value) }
        }

    private fun json(
        caller: TestUser,
        vararg query: Pair<String, String>,
    ): String =
        find(caller, *query)
            .andExpect { status { isOk() } }
            .andReturn()
            .response.contentAsString

    private fun namesIn(json: String): List<String> = JsonPath.read(json, "$.content[*].name")

    // Whole numbers come back from JsonPath as Integer; a decimal would come back as Double
    private fun balanceIn(
        json: String,
        group: Group,
    ): Any = JsonPath.read<List<Any>>(json, "$.content[?(@.id == '${group.id}')].yourBalance").single()

    private fun queriesToList(
        caller: TestUser,
        vararg query: Pair<String, String>,
    ): Long {
        val statistics = entityManagerFactory.unwrap(SessionFactory::class.java).statistics
        statistics.isStatisticsEnabled = true
        statistics.clear()
        try {
            find(caller, "size" to "100", *query).andExpect { status { isOk() } }
            return statistics.prepareStatementCount
        } finally {
            statistics.isStatisticsEnabled = false
        }
    }

    private fun expenseBody(
        paidBy: TestUser,
        shares: List<Pair<TestUser, Long>>,
    ): String {
        val splits = shares.joinToString(",") { (user, share) -> """{"userId":"${user.id}","amount":$share}""" }
        return """
            {"title": "Dinner", "amount": ${shares.sumOf { it.second }}, "expenseDate": "$today",
             "payers": [{"userId":"${paidBy.id}"}], "splitType": "EXACT", "splits": [$splits]}
            """.trimIndent()
    }

    private fun addExpense(
        group: Group,
        paidBy: TestUser,
        shares: List<Pair<TestUser, Long>>,
    ): UUID {
        val json =
            mockMvc
                .post("/api/v1/groups/${group.id}/expenses") {
                    header("Authorization", ama.bearer)
                    contentType = MediaType.APPLICATION_JSON
                    content = expenseBody(paidBy, shares)
                }.andExpect { status { isCreated() } }
                .andReturn()
                .response.contentAsString
        return UUID.fromString(JsonPath.read(json, "$.id"))
    }

    private fun editExpense(
        group: Group,
        expenseId: UUID,
        paidBy: TestUser,
        shares: List<Pair<TestUser, Long>>,
    ) {
        mockMvc
            .put("/api/v1/groups/${group.id}/expenses/$expenseId") {
                header("Authorization", ama.bearer)
                contentType = MediaType.APPLICATION_JSON
                content = expenseBody(paidBy, shares)
            }.andExpect { status { isOk() } }
    }

    private fun deleteExpense(
        group: Group,
        expenseId: UUID,
    ) {
        mockMvc
            .delete("/api/v1/groups/${group.id}/expenses/$expenseId") { header("Authorization", ama.bearer) }
            .andExpect { status { isNoContent() } }
    }

    private fun addSettlement(
        group: Group,
        from: TestUser,
        to: TestUser,
        amount: Long,
        status: String,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO settlements (id, group_id, payer_id, recipient_id, amount, status, proof_type, proof_reference, resolved_at, dispute_reason)
            VALUES (?, ?, ?, ?, ?, ?::varchar, 'TRANSACTION_REFERENCE', 'test',
                    CASE WHEN ?::varchar = 'PENDING' THEN NULL ELSE now() END, CASE WHEN ?::varchar = 'DISPUTED' THEN 'test' END)
            """.trimIndent(),
            UUID.randomUUID(),
            group.id,
            from.id,
            to.id,
            amount,
            status,
            status,
            status,
        )
    }
}
