package com.devspace.fairshareapi.shared

import com.devspace.fairshareapi.groups.domain.Group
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
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

/** `q` on the long lists: a group's expenses, settlements and activity, and a person's notifications. */
class SearchIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    @Autowired
    private lateinit var entityManagerFactory: EntityManagerFactory

    // Ama is the admin; Kofi and Yaw are members
    private lateinit var ama: TestUser
    private lateinit var kofi: TestUser
    private lateinit var yaw: TestUser
    private lateinit var outsider: TestUser
    private lateinit var group: Group

    private val today = LocalDate.now(ZoneOffset.UTC)
    private val expenses get() = "/api/v1/groups/${group.id}/expenses"
    private val settlements get() = "/api/v1/groups/${group.id}/settlements"
    private val activity get() = "/api/v1/groups/${group.id}/audit-logs"
    private val notifications = "/api/v1/notifications"

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        kofi = createUser("Kofi")
        yaw = createUser("Yaw")
        outsider = createUser("Outsider")
        group = createGroup(ama, kofi, yaw)
    }

    /** Other suites' cleanup knows nothing of settlements, so this test removes its own rows. */
    @AfterEach
    fun tearDown() {
        transactionTemplate.executeWithoutResult {
            jdbcTemplate.update("DELETE FROM settlements WHERE group_id = ?", group.id)
            jdbcTemplate.update("DELETE FROM expenses WHERE group_id = ?", group.id)
        }
    }

    @Test
    fun `expenses are found by title, category, notes or who paid, in any case`() {
        addExpense("Lisbon hotel", listOf(ama))
        addExpense("Taxi", listOf(ama), category = "LISBON trip")
        addExpense("Tickets", listOf(ama), notes = "for the lisbon tram")
        addExpense("Dinner", listOf(kofi))

        assertThat(titles("q" to "lisbon")).containsExactlyInAnyOrder("Lisbon hotel", "Taxi", "Tickets")
        assertThat(titles("q" to "  KOF ")).containsExactly("Dinner")
        assertThat(titles("q" to "nothing like it")).isEmpty()
        // The amount and who only shares it aren't searched
        assertThat(titles("q" to "300")).isEmpty()
        assertThat(titles("q" to "yaw")).isEmpty()
        listOf("", "   ").forEach { assertThat(titles("q" to it)).isEqualTo(titles()).hasSize(4) }
    }

    @Test
    fun `an expense with several payers who match is listed and counted once`() {
        jdbcTemplate.update("UPDATE users SET display_name = 'Kofi Yaw' WHERE id = ?", yaw.id)
        addExpense("Rent", listOf(kofi, yaw))

        find(ama, expenses, "q" to "kofi").andExpect {
            jsonPath("$.content.length()") { value(1) }
            jsonPath("$.page.totalElements") { value(1) }
        }
    }

    @Test
    fun `searching expenses works with their filters, order and pages`() {
        listOf("Trip C", "Trip A", "Trip B").forEach { addExpense(it, listOf(kofi), category = "Travel") }
        addExpense("Trip D", listOf(ama), category = "Travel")
        addExpense("Trip E", listOf(kofi), category = "Food")
        addExpense("Bus", listOf(kofi), category = "Travel")
        val deleted = addExpense("Trip F", listOf(kofi), category = "Travel")
        delete(deleted)
        val query = arrayOf("q" to "trip", "category" to "travel", "payerId" to kofi.id.toString(), "sort" to "title", "size" to "2")

        assertThat(titles(*query)).containsExactly("Trip A", "Trip B")
        assertThat(titles(*query, "page" to "1")).containsExactly("Trip C")
        find(ama, expenses, *query).andExpect { jsonPath("$.page.totalElements") { value(3) } }
        find(ama, expenses, *query, "includeDeleted" to "true").andExpect { jsonPath("$.page.totalElements") { value(4) } }
    }

    @Test
    fun `settlements are found by either person, the note or the payment reference`() {
        val first = addSettlement(kofi, ama, note = "For the Lisbon hotel", reference = "MOMO-1")
        val second = addSettlement(yaw, ama, note = null, reference = "BANK-2", status = "CONFIRMED")

        assertThat(ids(settlements, "q" to "KOFI")).containsExactly(first)
        assertThat(ids(settlements, "q" to "ama")).containsExactlyInAnyOrder(first, second)
        assertThat(ids(settlements, "q" to "lisbon")).containsExactly(first)
        assertThat(ids(settlements, "q" to "bank")).containsExactly(second)
        assertThat(ids(settlements, "q" to "300")).isEmpty()
        assertThat(ids(settlements, "q" to " ")).hasSize(2)
        find(ama, settlements, "q" to "ama", "status" to "CONFIRMED", "userId" to yaw.id.toString(), "sort" to "amount", "size" to "1")
            .andExpect {
                jsonPath("$.content[0].id") { value(second) }
                jsonPath("$.page.totalElements") { value(1) }
            }
        find(ama, settlements, "q" to "ama", "size" to "1").andExpect { jsonPath("$.page.totalPages") { value(2) } }
    }

    @Test
    fun `activity is found by who did it or the title of what it was about`() {
        addExpense("Lisbon hotel", listOf(ama))
        val dinner = addExpense("Dinner", listOf(kofi), by = kofi)
        delete(dinner)

        assertThat(actions("q" to "lisbon")).containsExactly("EXPENSE_CREATED")
        // Created by Kofi, and deleted by Ama, whose entry has the title only in what was there before
        assertThat(actions("q" to "dinner")).containsExactly("EXPENSE_DELETED", "EXPENSE_CREATED")
        assertThat(actions("q" to "KOFI")).containsExactly("EXPENSE_CREATED")
        assertThat(actions("q" to "")).hasSize(3)
        assertThat(actions("q" to "dinner", "actorId" to ama.id.toString(), "resourceType" to "EXPENSE")).containsExactly("EXPENSE_DELETED")
        find(ama, activity, "q" to "dinner", "size" to "1").andExpect { jsonPath("$.page.totalElements") { value(2) } }
    }

    @Test
    fun `notifications are found by what they say, with the person's current name`() {
        addExpense("Lisbon hotel", listOf(ama))
        addExpense("Dinner", listOf(kofi), by = kofi)

        assertThat(noticesTo(yaw, "q" to "LISBON")).containsExactly("Ama added Lisbon hotel")
        assertThat(noticesTo(yaw, "q" to "kofi added")).containsExactly("Kofi added Dinner")
        // The body has the amount
        assertThat(noticesTo(yaw, "q" to "3.00")).hasSize(2)
        assertThat(noticesTo(yaw, "q" to " ")).hasSize(2)
        find(yaw, notifications, "q" to "added", "read" to "false", "groupId" to group.id.toString(), "size" to "1")
            .andExpect { jsonPath("$.page.totalElements") { value(2) } }
        assertThat(noticesTo(yaw, "q" to "added", "read" to "true")).isEmpty()

        jdbcTemplate.update("UPDATE users SET display_name = 'Deleted user' WHERE id = ?", kofi.id)
        assertThat(noticesTo(yaw, "q" to "kofi")).isEmpty()
        assertThat(noticesTo(yaw, "q" to "deleted user")).containsExactly("Deleted user added Dinner")
    }

    @Test
    fun `percent signs, underscores and backslashes are ordinary characters in every list`() {
        listOf("100% fun", "under_score", "back\\slash", "Plain").forEach {
            addExpense(it, listOf(ama))
            addSettlement(kofi, ama, note = it, reference = "ref", status = "CONFIRMED")
        }

        mapOf("%" to "100% fun", "_" to "under_score", "\\" to "back\\slash").forEach { (q, found) ->
            assertThat(titles("q" to q)).containsExactly(found)
            assertThat(JsonPath.read<List<String>>(json(ama, settlements, "q" to q), "$.content[*].note")).containsExactly(found)
            assertThat(JsonPath.read<List<String>>(json(ama, activity, "q" to q), "$.content[*].after.title")).containsExactly(found)
            assertThat(noticesTo(yaw, "q" to q)).containsExactly("Ama added $found")
        }
    }

    @Test
    fun `a search that is too long or has control characters is refused in every list`() {
        listOf(expenses, settlements, activity, notifications).forEach { list ->
            find(ama, list, "q" to "a".repeat(100)).andExpect { status { isOk() } }
            listOf("a".repeat(101), "a\nb").forEach { q ->
                find(ama, list, "q" to q).andExpect {
                    status { isBadRequest() }
                    jsonPath("$.error.code") { value("VALIDATION_ERROR") }
                    jsonPath("$.error.details[0].field") { value("q") }
                }
            }
        }
    }

    @Test
    fun `nobody finds anything in a group they aren't in, and only admins search activity`() {
        addExpense("Lisbon hotel", listOf(ama))

        listOf(expenses, settlements, activity).forEach { list ->
            find(outsider, list, "q" to "lisbon").andExpect { status { isForbidden() } }
        }
        find(kofi, activity, "q" to "lisbon").andExpect { status { isForbidden() } }
        assertThat(noticesTo(outsider, "q" to "lisbon")).isEmpty()

        val other = createGroup(outsider, kofi)
        find(outsider, "/api/v1/groups/${other.id}/expenses", "q" to "lisbon").andExpect {
            jsonPath("$.page.totalElements") { value(0) }
        }
    }

    @Test
    fun `a search takes the same number of queries however much it finds`() {
        addExpense("Trip", listOf(ama))
        addSettlement(kofi, ama, note = "Trip", reference = "ref", status = "CONFIRMED")
        val lists = listOf(ama to expenses, ama to settlements, ama to activity, yaw to notifications)

        fun count() = lists.map { (caller, list) -> entityManagerFactory.countQueries { json(caller, list, "q" to "trip") } }
        // Someone's first request ever also links their account
        count()
        val withOne = count()

        repeat(4) {
            addExpense("Trip $it", listOf(kofi, yaw), by = kofi)
            addSettlement(yaw, ama, note = "Trip", reference = "ref", status = "CONFIRMED")
        }

        assertThat(count()).isEqualTo(withOne)
    }

    /** Values are sent as they are, special characters included. */
    private fun find(
        caller: TestUser,
        list: String,
        vararg query: Pair<String, String>,
    ): ResultActionsDsl =
        mockMvc.get(list) {
            header("Authorization", caller.bearer)
            query.forEach { (name, value) -> param(name, value) }
        }

    private fun json(
        caller: TestUser,
        list: String,
        vararg query: Pair<String, String>,
    ): String =
        find(caller, list, *query)
            .andExpect { status { isOk() } }
            .andReturn()
            .response.contentAsString

    private fun titles(vararg query: Pair<String, String>): List<String> = JsonPath.read(json(ama, expenses, *query), "$.content[*].title")

    private fun ids(
        list: String,
        vararg query: Pair<String, String>,
    ): List<String> = JsonPath.read(json(ama, list, *query), "$.content[*].id")

    private fun actions(vararg query: Pair<String, String>): List<String> =
        JsonPath.read(json(ama, activity, *query), "$.content[*].action")

    private fun noticesTo(
        caller: TestUser,
        vararg query: Pair<String, String>,
    ): List<String> = JsonPath.read(json(caller, notifications, *query), "$.content[*].title")

    /** 3.00 paid in equal parts by [paidBy] and shared by everyone in the group. */
    private fun addExpense(
        title: String,
        paidBy: List<TestUser>,
        category: String? = null,
        notes: String? = null,
        by: TestUser = ama,
    ): UUID {
        val payers = paidBy.joinToString(",") { """{"userId":"${it.id}","amount":${300 / paidBy.size}}""" }
        val splits = listOf(ama, kofi, yaw).joinToString(",") { """{"userId":"${it.id}","amount":100}""" }

        fun text(value: String?) = value?.let { "\"${it.replace("\\", "\\\\")}\"" }
        val json =
            mockMvc
                .post(expenses) {
                    header("Authorization", by.bearer)
                    contentType = MediaType.APPLICATION_JSON
                    content =
                        """
                        {"title": ${text(title)}, "category": ${text(category)}, "notes": ${text(notes)}, "amount": 300,
                         "expenseDate": "$today", "payers": [$payers], "splitType": "EXACT", "splits": [$splits]}
                        """.trimIndent()
                }.andExpect { status { isCreated() } }
                .andReturn()
                .response.contentAsString
        return UUID.fromString(JsonPath.read(json, "$.id"))
    }

    private fun delete(expenseId: UUID) {
        mockMvc
            .delete("$expenses/$expenseId") { header("Authorization", ama.bearer) }
            .andExpect { status { isNoContent() } }
    }

    private fun addSettlement(
        from: TestUser,
        to: TestUser,
        note: String?,
        reference: String,
        status: String = "PENDING",
    ): String {
        val id = UUID.randomUUID()
        jdbcTemplate.update(
            """
            INSERT INTO settlements (id, group_id, payer_id, recipient_id, amount, status, proof_type, proof_reference, note, resolved_at)
            VALUES (?, ?, ?, ?, 300, ?::varchar, 'TRANSACTION_REFERENCE', ?, ?, CASE WHEN ?::varchar = 'PENDING' THEN NULL ELSE now() END)
            """.trimIndent(),
            id,
            group.id,
            from.id,
            to.id,
            status,
            reference,
            note,
            status,
        )
        return id.toString()
    }
}
