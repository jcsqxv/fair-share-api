package com.devspace.fairshareapi.expenses.objections

import com.devspace.fairshareapi.groups.domain.Group
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.http.HttpMethod
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

/** Objecting to an expense, sorting it out, and what that means for everyone's balance. */
class ObjectionIntegrationTest : ObjectionTestBase() {
    // Ama is the admin and adds the expenses
    private lateinit var ama: TestUser
    private lateinit var kofi: TestUser
    private lateinit var yaw: TestUser
    private lateinit var esi: TestUser
    private lateinit var group: Group

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        kofi = createUser("Kofi")
        yaw = createUser("Yaw")
        esi = createUser("Esi")
        group = newGroup(ama, kofi, yaw, esi)
    }

    /** Ama paid 600 and Kofi 300; Ama, Yaw and Esi share it equally. */
    private fun dinner() = group.add(ama, listOf(ama to 600, kofi to 300), listOf(ama to 300, yaw to 300, esi to 300))

    @Test
    fun `someone who only shares in it puts their share on hold, taken from the payers by what they paid`() {
        val dinner = dinner()
        val others = group.balances()[esi.id]

        val details = group.objectTo(yaw, dinner).ok().json

        assertThat(group.balances()).isEqualTo(mapOf(ama.id to 100L, kofi.id to 200L, esi.id to others))
        assertThat(details.read<Int>("$.groupAmountOnHold")).isEqualTo(300)
        assertThat(onHold(details, "splits")).isEqualTo(mapOf(ama.id to 0, yaw.id to 300, esi.id to 0))
        assertThat(onHold(details, "payers")).isEqualTo(mapOf(ama.id to 200, kofi.id to 100))
        assertThat(details.read<String>("$.objections[0].reason")).isEqualTo("I wasn't there")
        assertThat(details.read<String>("$.objections[0].person.displayName")).isEqualTo("Yaw")
        assertThat(details.read<Int>("$.version")).isEqualTo(1)
        group.assertConsistent(listOf(ama, kofi, yaw, esi))
    }

    @Test
    fun `an objection by a payer holds the whole expense, and ending it leaves the other objections`() {
        val dinner = dinner()
        val before = group.balances()
        group.objectTo(yaw, dinner).ok()
        val withYaw = group.balances()

        group.objectTo(kofi, dinner).ok()
        assertThat(group.balances()).isEmpty()

        group.act(kofi, dinner, objectionOf(kofi, dinner), "accept").ok()
        assertThat(group.balances()).isEqualTo(withYaw)
        group.act(yaw, dinner, objectionOf(yaw, dinner), "accept").ok()
        assertThat(group.balances()).isEqualTo(before)
    }

    @Test
    fun `only someone else named in the expense can object, and only on the version they saw`() {
        val dinner = group.add(ama, listOf(ama to 600), listOf(ama to 300, yaw to 300))

        group.objectTo(ama, dinner).refused(403, "ACCESS_DENIED")
        group.objectTo(esi, dinner).refused(403, "ACCESS_DENIED")
        group.objectTo(createUser("Outsider"), dinner).refused(403, "ACCESS_DENIED")
        assertThat(canObject(ama, dinner)).isFalse()
        assertThat(canObject(esi, dinner)).isFalse()
        assertThat(canObject(yaw, dinner)).isTrue()

        group.edit(ama, dinner, expenseBody(listOf(ama to 600), listOf(ama to 300, yaw to 300), title = "Supper")).ok()
        group.objectTo(yaw, dinner, version = 1).refused(409, "EDIT_CONFLICT")
        group.objectTo(yaw, dinner, version = 2).ok()
        assertThat(canObject(yaw, dinner)).isFalse()
    }

    @Test
    fun `a reason and an answer are required, up to 500 characters, without control characters`() {
        val dinner = dinner()
        listOf("", "  ", "a".repeat(501), "a\\u0000b").forEach { group.objectTo(yaw, dinner, reason = it).refused(400, "VALIDATION_ERROR") }
        send(
            HttpMethod.POST,
            yaw,
            "/groups/${group.id}/expenses/$dinner/objections",
            """{"reason": "No"}""",
        ).refused(400, "VALIDATION_ERROR")
        group.objectTo(yaw, dinner, reason = " ${"é".repeat(498)} ").ok()
        val objection = objectionOf(yaw, dinner)
        listOf("", "a".repeat(501), "a\\u0007b").forEach { group.answer(ama, dinner, objection, it).refused(400, "VALIDATION_ERROR") }
        assertThat(
            group
                .answer(ama, dinner, objection, "Line one\\nline two")
                .ok()
                .json
                .read<String>("$.objections[0].answer"),
        ).isEqualTo("Line one\nline two")
    }

    @Test
    fun `repeating any step changes nothing more and tells nobody again`() {
        val dinner = dinner()
        assertThat(group.objectTo(yaw, dinner).replayed).isFalse()
        val objection = objectionOf(yaw, dinner)
        val steps =
            listOf(
                { group.objectTo(yaw, dinner) },
                { group.answer(ama, dinner, objection) },
                { group.act(yaw, dinner, objection, "insist") },
                { group.act(yaw, dinner, objection, "accept") },
            )
        steps.forEach { step ->
            step().ok()
            val before = traces(dinner)
            step().ok()
            assertThat(traces(dinner)).isEqualTo(before)
        }
        assertThat(traces(dinner).first()).isEqualTo(1L)
        // Late, after it was ended
        group.objectTo(yaw, dinner).refused(400, "INVALID_STATE_TRANSITION")
        group.act(yaw, dinner, objection, "insist").refused(400, "INVALID_STATE_TRANSITION")
        // While one is open, another one with other words is refused, also once the expense was renamed
        group.objectTo(esi, dinner).ok()
        group.objectTo(esi, dinner, reason = "Something else").refused(400, "INVALID_STATE_TRANSITION")
        group.edit(ama, dinner, expenseBody(listOf(ama to 600, kofi to 300), dinnerShares(), title = "Supper")).ok()
        assertThat(group.objectTo(esi, dinner).ok().replayed).isTrue()
    }

    private fun dinnerPayers() = listOf(ama to 600L, kofi to 300L)

    private fun dinnerShares() = listOf(ama to 300L, yaw to 300L, esi to 300L)

    @Test
    fun `it is answered once, by whoever added or paid the expense, and the details say who may do what`() {
        val dinner = dinner()
        group.objectTo(yaw, dinner).ok()
        val objection = objectionOf(yaw, dinner)
        assertThat(may(ama, dinner)).isEqualTo(listOf(true, false, false))
        assertThat(may(kofi, dinner)).isEqualTo(listOf(true, false, false))
        assertThat(may(yaw, dinner)).isEqualTo(listOf(false, true, false))
        assertThat(may(esi, dinner)).isEqualTo(listOf(false, false, false))
        group.answer(yaw, dinner, objection).refused(403, "ACCESS_DENIED")
        group.answer(esi, dinner, objection).refused(403, "ACCESS_DENIED")
        group.act(yaw, dinner, objection, "insist").refused(400, "INVALID_STATE_TRANSITION")
        group.answer(kofi, dinner, UUID.randomUUID()).refused(404, "OBJECTION_NOT_FOUND")
        val held = group.balances()

        group.answer(kofi, dinner, objection).ok()
        group.answer(ama, dinner, objection).refused(400, "INVALID_STATE_TRANSITION")
        group.answer(kofi, dinner, objection, "Another answer").refused(400, "INVALID_STATE_TRANSITION")
        assertThat(may(kofi, dinner)).isEqualTo(listOf(false, false, false))
        assertThat(may(yaw, dinner)).isEqualTo(listOf(false, true, true))
        listOf("accept", "insist").forEach { group.act(ama, dinner, objection, it).refused(403, "ACCESS_DENIED") }

        assertThat(
            group
                .act(yaw, dinner, objection, "insist")
                .ok()
                .json
                .read<String>("$.objections[0].status"),
        ).isEqualTo("INSISTED")
        assertThat(may(yaw, dinner)).isEqualTo(listOf(false, true, false))
        assertThat(group.balances()).isEqualTo(held)
        // Whoever added it and its payers are told once, in the app and by email
        group.act(yaw, dinner, objection, "insist").ok()
        listOf("notifications WHERE type", "email_outbox WHERE notification_type").forEach {
            assertThat(
                jdbcTemplate.queryForList(
                    "SELECT user_id FROM $it = 'EXPENSE_OBJECTION_INSISTED' AND resource_id = ?",
                    UUID::class.java,
                    dinner,
                ),
            ).`as`(it).containsExactlyInAnyOrder(ama.id, kofi.id)
        }
        group.act(yaw, dinner, objection, "accept").ok()
        assertThat(may(yaw, dinner)).isEqualTo(listOf(false, false, false))
    }

    @Test
    fun `a payer who objects can't answer themself`() {
        val dinner = dinner()
        group.objectTo(kofi, dinner).ok()

        group.answer(kofi, dinner, objectionOf(kofi, dinner)).refused(403, "ACCESS_DENIED")
        assertThat(may(kofi, dinner)).isEqualTo(listOf(false, true, false))
    }

    @Test
    fun `saying that it is right is final until the expense changes for them`() {
        val dinner = dinner()
        group.objectTo(yaw, dinner).ok()
        group.act(yaw, dinner, objectionOf(yaw, dinner), "accept").ok()
        assertThat(canObject(yaw, dinner)).isFalse()

        // Only Ama's and Esi's parts change
        group.edit(ama, dinner, expenseBody(dinnerPayers(), listOf(ama to 200, yaw to 300, esi to 400))).ok()
        assertThat(canObject(yaw, dinner)).isFalse()
        group.objectTo(yaw, dinner, version = 2).refused(400, "INVALID_STATE_TRANSITION")

        group.edit(ama, dinner, expenseBody(dinnerPayers(), listOf(ama to 300, yaw to 200, esi to 400))).ok()
        assertThat(canObject(yaw, dinner)).isTrue()
        group.objectTo(yaw, dinner, version = 3).ok()
    }

    @Test
    fun `someone who has settled up can't object until the expense changes for them`() {
        val old = group.add(ama, listOf(ama to 600), listOf(ama to 300, yaw to 300))
        group.pay(yaw, ama, 100)
        // They still owe something, so they haven't settled up
        assertThat(canObject(yaw, old)).isTrue()
        group.pay(yaw, ama, 200)

        assertThat(canObject(yaw, old)).isFalse()
        group.objectTo(yaw, old).refused(400, "ALREADY_SETTLED_UP")
        val new = group.add(ama, listOf(ama to 600), listOf(ama to 300, yaw to 300))
        assertThat(canObject(yaw, new)).isTrue()

        // The payers change, though not their share
        group.edit(ama, old, expenseBody(listOf(kofi to 600), listOf(ama to 300, yaw to 300))).ok()
        assertThat(canObject(yaw, old)).isTrue()
    }

    @Test
    fun `an objection made before settling up goes on`() {
        val dinner = group.add(ama, listOf(ama to 600), listOf(ama to 300, yaw to 300))
        val lunch = group.add(ama, listOf(ama to 200), listOf(yaw to 200))
        group.objectTo(yaw, dinner).ok()
        group.pay(yaw, ama, 200)

        assertThat(group.balances()).isEmpty()
        assertThat(canObject(yaw, lunch)).isFalse()
        group.act(yaw, dinner, objectionOf(yaw, dinner), "accept").ok()
        assertThat(group.balances()).isEqualTo(mapOf(ama.id to 300L, yaw.id to -300L))
        group.objectTo(yaw, dinner).refused(400, "INVALID_STATE_TRANSITION")
    }

    @Test
    fun `an edit that changes their part ends the objection, and any other keeps it`() {
        val dinner = dinner()
        group.objectTo(yaw, dinner).ok()
        group.objectTo(esi, dinner).ok()

        // A new title and date, then a larger share for Ama, paid by the same people
        val yesterday = LocalDate.now(ZoneOffset.UTC).minusDays(1)
        group.edit(ama, dinner, expenseBody(dinnerPayers(), dinnerShares(), title = "Supper", date = yesterday)).ok()
        val larger = group.edit(ama, dinner, expenseBody(listOf(ama to 800, kofi to 300), listOf(ama to 500, yaw to 300, esi to 300)))
        assertThat(larger.json.read<List<String>>("$.objections[*].status")).containsExactly("OPEN", "OPEN")
        assertThat(larger.json.read<Int>("$.groupAmountOnHold")).isEqualTo(600)

        val smaller = group.edit(ama, dinner, expenseBody(dinnerPayers(), listOf(ama to 500, yaw to 100, esi to 300))).ok().json
        assertThat(smaller.read<List<String>>("$.objections[*].status")).containsExactly("EXPENSE_CHANGED", "OPEN")
        assertThat(smaller.read<Int>("$.groupAmountOnHold")).isEqualTo(300)
        assertThat(canObject(yaw, dinner)).isTrue()

        // Other payers change it for everyone
        val paidByKofi = group.edit(ama, dinner, expenseBody(listOf(kofi to 900), listOf(ama to 500, yaw to 100, esi to 300))).ok().json
        assertThat(paidByKofi.read<Int>("$.groupAmountOnHold")).isZero()
        group.assertConsistent(listOf(ama, kofi, yaw, esi))
    }

    @Test
    fun `deleting and restoring the expense keeps the objection`() {
        val dinner = dinner()
        group.objectTo(yaw, dinner).ok()
        val held = group.balances()

        send(HttpMethod.DELETE, ama, "/groups/${group.id}/expenses/$dinner").ok()
        assertThat(group.balances()).isEmpty()
        assertThat(may(yaw, dinner)).isEqualTo(listOf(false, false, false))
        group.act(yaw, dinner, objectionOf(yaw, dinner), "accept").refused(404, "EXPENSE_NOT_FOUND")

        val restored = send(HttpMethod.POST, ama, "/groups/${group.id}/expenses/$dinner/restore").ok().json
        assertThat(restored.read<String>("$.objections[0].status")).isEqualTo("OPEN")
        assertThat(group.balances()).isEqualTo(held)
    }

    @Test
    fun `an archived group refuses every step`() {
        val dinner = dinner()
        group.objectTo(yaw, dinner).ok()
        val objection = objectionOf(yaw, dinner)
        send(HttpMethod.POST, ama, "/groups/${group.id}/archive").ok()

        group.objectTo(esi, dinner).refused(400, "ARCHIVED_GROUP")
        group.answer(ama, dinner, objection).refused(400, "ARCHIVED_GROUP")
        listOf("accept", "insist").forEach { group.act(yaw, dinner, objection, it).refused(400, "ARCHIVED_GROUP") }
        assertThat(canObject(esi, dinner)).isFalse()
        assertThat(may(yaw, dinner)).isEqualTo(listOf(false, false, false))
    }

    @Test
    fun `what is on hold doesn't keep anyone from leaving, and stays on hold and visible`() {
        val dinner = group.add(ama, listOf(ama to 600), listOf(ama to 300, yaw to 300))
        group.objectTo(yaw, dinner).ok()
        group.leave(yaw).ok()

        group.act(yaw, dinner, objectionOf(yaw, dinner), "accept").refused(403, "ACCESS_DENIED")
        val details = group.details(ama, dinner)
        assertThat(details.read<String>("$.objections[0].status")).isEqualTo("OPEN")
        assertThat(details.read<Int>("$.groupAmountOnHold")).isEqualTo(300)
        assertThat(group.balances()).isEmpty()
        val members = send(HttpMethod.GET, ama, "/groups/${group.id}/balances/totals").ok().json
        assertThat(members.read<List<Int>>("$.members[?(@.userId == '${yaw.id}')].shareOnHold")).containsExactly(300)
    }

    @Test
    fun `when the objection that held someone's part ends after they left, their part stays on hold until they are back`() {
        val dinner = dinner()
        group.objectTo(kofi, dinner).ok()
        group.leave(yaw).ok()

        // Kofi objected as a payer, so Yaw left owing nothing
        val accepted = group.act(kofi, dinner, objectionOf(kofi, dinner), "accept").ok().json
        assertThat(onHold(accepted, "splits")).isEqualTo(mapOf(ama.id to 0, yaw.id to 300, esi.id to 0))
        assertThat(group.balances()).isEqualTo(mapOf(ama.id to 100L, kofi.id to 200L, esi.id to -300L))
        group.assertConsistent(listOf(ama, kofi, yaw, esi))
        assertThat(balances(ama).read<List<Any>>("$.onHold[0].objectedBy")).isEmpty()

        rejoin(yaw)
        assertThat(group.balances()).isEqualTo(mapOf(ama.id to 300L, kofi.id to 300L, yaw.id to -300L, esi.id to -300L))
    }

    @Test
    fun `nobody can object where that would give someone who left a balance`() {
        val dinner = group.add(ama, listOf(kofi to 600), listOf(yaw to 300, esi to 300))
        group.pay(yaw, kofi, 300)
        group.pay(esi, kofi, 100)
        val lunch = group.add(kofi, listOf(esi to 200), listOf(kofi to 200))
        group.leave(kofi).ok()

        // Esi hasn't settled up by a payment, but only Kofi, who left, could give the money back
        group.objectTo(esi, dinner).refused(400, "FORMER_MEMBER_BALANCE")
        assertThat(canObject(esi, dinner)).isFalse()
        assertThat(group.details(ama, lunch).read<Boolean>("$.canObject")).isFalse()
        assertThat(group.balances()).isEmpty()
    }

    @Test
    fun `a deleted account keeps no name in an objection`() {
        val dinner = group.add(ama, listOf(ama to 600), listOf(ama to 300, yaw to 300))
        group.objectTo(yaw, dinner).ok()

        send(HttpMethod.DELETE, yaw, "/account").ok()

        val body = send(HttpMethod.GET, ama, "/groups/${group.id}/expenses/$dinner").ok().body
        assertThat(body).contains("Deleted user").doesNotContain("Yaw")
        assertThat(balances(ama).read<String>("$.onHold[0].objectedBy[0].displayName")).isEqualTo("Deleted user")
        val told = send(HttpMethod.GET, ama, "/notifications").ok()
        assertThat(told.body).contains("Deleted user objected to Dinner").doesNotContain("Yaw")
    }

    @Test
    fun `the lists and the balances say what is on hold, and the figures still add up`() {
        val dinner = dinner()
        val lunch = group.add(ama, listOf(ama to 100), listOf(yaw to 100))
        group.objectTo(yaw, dinner).ok()

        val list = send(HttpMethod.GET, yaw, "/groups/${group.id}/expenses").ok().json
        assertThat(list.read<List<Int>>("$.content[?(@.id == '$dinner')].groupAmountOnHold")).containsExactly(300)
        assertThat(list.read<List<Int>>("$.content[?(@.id == '$lunch')].groupAmountOnHold")).containsExactly(0)
        assertThat(list.read<List<Int>>("$.content[?(@.id == '$dinner')].yourGroupShare")).containsExactly(300)

        val balances = balances(kofi)
        assertThat(balances.read<Int>("$.totalOwed")).isEqualTo(200)
        assertThat(balances.read<Map<String, Any>>("$.onHold[0]") - "expenseDate").isEqualTo(
            mapOf(
                "expenseId" to "$dinner",
                "title" to "Dinner",
                "amount" to 300,
                "yourPaid" to 100,
                "yourShare" to 0,
                "objectedBy" to listOf(mapOf("userId" to "${yaw.id}", "displayName" to "Yaw")),
            ),
        )
        val totals = send(HttpMethod.GET, ama, "/groups/${group.id}/balances/totals").ok().json
        totals.read<List<Map<String, Any>>>("$.members[*]").forEach {
            fun figure(name: String) = (it.getValue(name) as Number).toLong()
            assertThat(figure("paid") - figure("share") + figure("sent") - figure("received")).isEqualTo(figure("balance"))
        }
        assertThat(totals.read<List<Int>>("$.members[?(@.userId == '${ama.id}')].paidOnHold")).containsExactly(200)
        assertThat(balances(yaw).read<Int>("$.totalOwing")).isEqualTo(100)
    }

    @Test
    fun `both sides are told, by email too, and a reason is never in a subject`() {
        val dinner = dinner()
        group.objectTo(yaw, dinner, reason = "Secret reason").ok()
        group.answer(ama, dinner, objectionOf(yaw, dinner), "Secret answer").ok()
        group.act(yaw, dinner, objectionOf(yaw, dinner), "accept").ok()
        group.objectTo(esi, dinner, reason = "Secret reason").ok()
        group.edit(ama, dinner, expenseBody(dinnerPayers(), listOf(ama to 400, yaw to 300, esi to 200))).ok()

        val sent = "SELECT user_id, %s AS type FROM %s WHERE resource_id = ? AND %s LIKE 'EXPENSE_OBJECT%%'"
        val expected =
            listOf(
                ama.id to "EXPENSE_OBJECTED",
                kofi.id to "EXPENSE_OBJECTED",
                yaw.id to "EXPENSE_OBJECTION_ANSWERED",
                ama.id to "EXPENSE_OBJECTION_ENDED",
                kofi.id to "EXPENSE_OBJECTION_ENDED",
                ama.id to "EXPENSE_OBJECTED",
                kofi.id to "EXPENSE_OBJECTED",
                esi.id to "EXPENSE_OBJECTION_ENDED",
                kofi.id to "EXPENSE_OBJECTION_ENDED",
            )
        listOf("notifications" to "type", "email_outbox" to "notification_type").forEach { (table, column) ->
            val rows = jdbcTemplate.queryForList(sent.format(column, table, column), dinner).map { it["user_id"] to it["type"] }
            assertThat(rows).`as`(table).containsExactlyInAnyOrderElementsOf(expected)
        }
        val subjects = jdbcTemplate.queryForList("SELECT subject FROM email_outbox WHERE resource_id = ?", String::class.java, dinner)
        assertThat(subjects).hasSize(9).noneMatch { it!!.contains("Secret") }
        val bodies = jdbcTemplate.queryForList("SELECT body FROM email_outbox WHERE resource_id = ?", String::class.java, dinner)
        assertThat(bodies).contains("Secret reason", "Secret answer")
    }

    @Test
    fun `the group's activity shows every step`() {
        val dinner = dinner()
        group.objectTo(yaw, dinner).ok()
        group.answer(ama, dinner, objectionOf(yaw, dinner)).ok()
        group.act(yaw, dinner, objectionOf(yaw, dinner), "insist").ok()
        group.act(yaw, dinner, objectionOf(yaw, dinner), "accept").ok()
        group.objectTo(esi, dinner).ok()
        group.edit(ama, dinner, expenseBody(dinnerPayers(), listOf(ama to 400, yaw to 300, esi to 200))).ok()

        val activity = send(HttpMethod.GET, ama, "/groups/${group.id}/audit-logs?size=50").ok().json
        assertThat(activity.read<List<String>>("$.content[*].action")).contains(
            "EXPENSE_OBJECTED",
            "EXPENSE_OBJECTION_ANSWERED",
            "EXPENSE_OBJECTION_INSISTED",
            "EXPENSE_OBJECTION_ACCEPTED",
            "EXPENSE_OBJECTION_ENDED",
        )
    }

    private fun canObject(
        person: TestUser,
        expense: UUID,
    ) = group.details(person, expense).read<Boolean>("$.canObject")

    /** Whether the person may answer the first objection, say it is right and say it still isn't. */
    private fun may(
        person: TestUser,
        expense: UUID,
    ): List<Boolean> {
        val details = group.details(person, expense)
        return listOf("canAnswer", "canAccept", "canInsist").map { details.read("$.objections[0].$it") }
    }

    private fun balances(person: TestUser) = send(HttpMethod.GET, person, "/groups/${group.id}/balances").ok().json

    private fun onHold(
        details: com.jayway.jsonpath.DocumentContext,
        side: String,
    ): Map<UUID, Int> =
        details.read<List<Map<String, Any>>>("$.$side[*]").associate {
            UUID.fromString(it["userId"] as String) to it["groupAmountOnHold"] as Int
        }

    private fun rejoin(person: TestUser) {
        val url = send(HttpMethod.POST, ama, "/groups/${group.id}/invites/activate", INVITE).ok().json.read<String>("$.url")
        send(HttpMethod.POST, person, "/groups/join", """{"code": "${url.substringAfterLast("/")}"}""").ok()
    }

    /** What a repeated step must leave alone. */
    private fun traces(expense: UUID): List<Any?> =
        listOf(
            jdbcTemplate.queryForObject("SELECT count(*) FROM expense_objections WHERE expense_id = ?", Long::class.java, expense),
            jdbcTemplate.queryForObject("SELECT count(*) FROM notifications WHERE resource_id = ?", Long::class.java, expense),
            jdbcTemplate.queryForObject("SELECT count(*) FROM email_outbox WHERE resource_id = ?", Long::class.java, expense),
            jdbcTemplate.queryForObject("SELECT count(*) FROM audit_logs WHERE resource_id = ?", Long::class.java, expense),
            jdbcTemplate.queryForList("SELECT * FROM expense_objections WHERE expense_id = ?", expense).toString(),
            group.balances(),
        )

    private companion object {
        const val INVITE = """{"duration": "ONE_DAY"}"""
    }
}
