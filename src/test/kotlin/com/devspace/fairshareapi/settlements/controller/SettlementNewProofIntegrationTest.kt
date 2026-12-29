package com.devspace.fairshareapi.settlements.controller

import com.devspace.fairshareapi.expenses.balances.service.BalanceService
import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.shared.storage.S3ApiTestBase
import com.jayway.jsonpath.DocumentContext
import com.jayway.jsonpath.JsonPath
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.web.servlet.multipart
import org.springframework.test.web.servlet.request
import org.springframework.transaction.support.TransactionTemplate
import java.sql.Connection
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/** A disputed payment goes on with new proof, is confirmed or cancelled after all, or is closed. */
class SettlementNewProofIntegrationTest : S3ApiTestBase() {
    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    @Autowired
    private lateinit var balanceService: BalanceService

    // A USD group: Ama is the admin; Kofi and Yaw are members
    private lateinit var ama: TestUser
    private lateinit var kofi: TestUser
    private lateinit var yaw: TestUser
    private lateinit var group: Group

    private val executor = Executors.newFixedThreadPool(2)
    private val today = LocalDate.now(ZoneOffset.UTC)

    private data class Answer(
        val status: Int,
        val body: String,
        val replayed: Boolean,
    ) {
        val json: DocumentContext get() = JsonPath.parse(body)

        fun ok(): Answer = apply { assertThat(status).`as`(body).isLessThan(300) }

        fun refused(
            status: Int,
            code: String,
        ): Answer = apply { assertThat(this.status to json.read<String>("$.error.code")).`as`(body).isEqualTo(status to code) }

        fun may(): List<String> = listOf("canConfirm", "canDispute", "canSendProof", "canCancel").filter { json.read<Boolean>("$.$it") }
    }

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        kofi = createUser("Kofi")
        yaw = createUser("Yaw")
        group = createGroup(ama, kofi, yaw)
    }

    /** Other suites' cleanup knows nothing of settlements, so this test removes its own rows. */
    @AfterEach
    fun tearDown() {
        executor.shutdownNow()
        transactionTemplate.executeWithoutResult {
            jdbcTemplate.update("DELETE FROM settlements WHERE group_id = ?", group.id)
            jdbcTemplate.update("DELETE FROM expenses WHERE group_id = ?", group.id)
        }
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM settlement_earlier_proofs", Long::class.java)).isZero()
    }

    @Test
    fun `new proof continues the payment, as often as needed, and its history keeps every step`() {
        lend(ama, kofi, 300)
        val id = pay(kofi, ama, 300, reference = "FIRST", more = """, "note": "By phone", "settledAt": "${today.minusDays(3)}"""")
        dispute(ama, id, "Nothing came").ok()

        val sent =
            proof(
                kofi,
                id,
                """{"proofReference": " SECOND ", "note": " Look again ", "settledAt": "${today.minusDays(2)}"}""",
            ).ok().json
        assertThat(sent.read<String>("$.id")).isEqualTo(id.toString())
        assertThat(sent.read<String>("$.status")).isEqualTo("PENDING")
        assertThat(sent.read<Int>("$.amount")).isEqualTo(300)
        assertThat(sent.read<String>("$.proofReference")).isEqualTo("SECOND")
        assertThat(sent.read<String>("$.note")).isEqualTo("Look again")
        assertThat(sent.read<String>("$.settledAt")).isEqualTo(today.minusDays(2).toString())
        assertThat(sent.read<String>("$.disputeReason")).isEqualTo("Nothing came")
        assertThat(sent.read<String?>("$.resolvedAt")).isNull()

        dispute(ama, id, "Still nothing").ok()
        photo(kofi, id).ok()
        act(ama, id, "confirm").ok()

        val details = details(yaw, id).json
        assertThat(details.read<List<String>>("$.history[*].type")).containsExactly("PROOF", "DISPUTE", "PROOF", "DISPUTE", "PROOF")
        assertThat(details.read<List<String>>("$.history[*].person.displayName")).containsExactly("Kofi", "Ama", "Kofi", "Ama", "Kofi")
        assertThat(details.read<List<String?>>("$.history[*].proofReference")).containsExactly("FIRST", null, "SECOND", null, null)
        assertThat(details.read<List<String?>>("$.history[*].note")).containsExactly("By phone", null, "Look again", null, null)
        assertThat(details.read<List<String?>>("$.history[*].settledAt"))
            .containsExactly(today.minusDays(3).toString(), null, today.minusDays(2).toString(), null, today.toString())
        assertThat(details.read<List<String?>>("$.history[*].disputeReason"))
            .containsExactly(null, "Nothing came", null, "Still nothing", null)
        assertThat(details.read<List<String>>("$.history[*].at")).isSorted().doesNotHaveDuplicates()
        assertThat(details.read<String>("$.history[4].proofImageUrl")).contains("settlement-proofs/")
        assertThat(details.read<String>("$.disputeReason")).isEqualTo("Still nothing")
        assertThat(balances()).isEmpty()
    }

    @Test
    fun `an old photo stays, and a refused or repeated one leaves nothing behind`() {
        lend(ama, kofi, 300)
        val id = pay(kofi, ama, 300)
        dispute(ama, id).ok()
        photo(kofi, id).ok()
        val first = objectKeys().single()
        photo(kofi, id).refused(400, "INVALID_STATE_TRANSITION")
        assertThat(objectKeys()).containsExactly(first)

        dispute(ama, id).ok()
        val key = UUID.randomUUID()
        assertThat(photo(kofi, id, key).ok().replayed).isFalse()
        assertThat(objectKeys()).hasSize(2).contains(first)
        assertThat(photo(kofi, id, key).ok().replayed).isTrue()
        assertThat(objectKeys()).hasSize(2)

        dispute(ama, id).ok()
        proof(kofi, id).ok()
        assertThat(objectKeys()).hasSize(2)
        assertThat(details(ama, id).json.read<List<String?>>("$.history[?(@.proofType == 'IMAGE')].proofImageUrl"))
            .hasSize(2)
            .doesNotContainNull()
    }

    @Test
    fun `a retry with the same key sends the proof once`() {
        lend(ama, kofi, 300)
        val id = pay(kofi, ama, 300)
        dispute(ama, id).ok()
        val key = UUID.randomUUID()

        assertThat(proof(kofi, id, key = key).ok().replayed).isFalse()
        assertThat(proof(kofi, id, key = key).ok().replayed).isTrue()
        assertThat(details(kofi, id).json.read<List<Any>>("$.history")).hasSize(3)
        assertThat(notices(ama, "SETTLEMENT_PROOF_SENT")).hasSize(1)
        proof(kofi, id, """{"proofReference": "OTHER"}""", key).refused(422, "IDEMPOTENCY_KEY_REUSED")
    }

    @Test
    fun `new proof needs the same as a new payment's`() {
        lend(ama, kofi, 300)
        val id = pay(kofi, ama, 300)
        dispute(ama, id).ok()

        proof(kofi, id, "{}").refused(400, "BUSINESS_RULE_VIOLATION")
        proof(kofi, id, """{"proofReference": "A", "settledAt": "${today.plusDays(2)}"}""").refused(400, "BUSINESS_RULE_VIOLATION")
        proof(kofi, id, """{"proofReference": "${"x".repeat(201)}"}""").refused(400, "VALIDATION_ERROR")
        proof(kofi, UUID.randomUUID()).refused(404, "SETTLEMENT_NOT_FOUND")
        listOf(ama, yaw).forEach { proof(it, id).refused(403, "ACCESS_DENIED") }
        proof(createUser("Outsider"), id).refused(403, "ACCESS_DENIED")
        photo(yaw, id).refused(403, "ACCESS_DENIED")
        jdbcTemplate.update("UPDATE groups SET status = 'ARCHIVED' WHERE id = ?", group.id)
        proof(kofi, id).refused(400, "ARCHIVED_GROUP")
        photo(kofi, id).refused(400, "ARCHIVED_GROUP")
        assertThat(details(kofi, id).may()).isEmpty()

        assertThat(objectKeys()).isEmpty()
        assertThat(details(kofi, id).json.read<List<Any>>("$.history")).hasSize(2)
    }

    @Test
    fun `new proof for more than is owed by now is refused, and the payment can be cancelled and recorded again`() {
        lend(ama, kofi, 300)
        val id = pay(kofi, ama, 300)
        dispute(ama, id).ok()
        lend(kofi, ama, 100)

        val refusal = proof(kofi, id).refused(400, "SETTLEMENT_EXCEEDS_BALANCE").json
        assertThat(refusal.read<String>("$.error.message")).contains("200", "cancel it and record a new one")
        assertThat(refusal.read<String>("$.error.details[0].message")).isEqualTo("200")
        photo(kofi, id).refused(400, "SETTLEMENT_EXCEEDS_BALANCE")
        assertThat(objectKeys()).isEmpty()

        val cancelled = act(kofi, id, "cancel").ok()
        assertThat(cancelled.json.read<String>("$.status")).isEqualTo("CANCELLED")
        assertThat(cancelled.json.read<Boolean>("$.open")).isFalse()
        assertThat(cancelled.may()).isEmpty()
        assertThat(cancelled.json.read<List<String>>("$.history[*].type")).containsExactly("PROOF", "DISPUTE")
        assertThat(notices(ama, "SETTLEMENT_CANCELLED")).hasSize(1)
        pay(kofi, ama, 200)
    }

    @Test
    fun `the recipient can confirm a disputed payment, whatever is owed by now`() {
        lend(ama, kofi, 300)
        val id = pay(kofi, ama, 300)
        dispute(ama, id).ok()
        lend(kofi, ama, 100)
        act(kofi, id, "confirm").refused(403, "ACCESS_DENIED")

        val confirmed = act(ama, id, "confirm").ok().json
        assertThat(confirmed.read<String>("$.status")).isEqualTo("CONFIRMED")
        assertThat(confirmed.read<List<String>>("$.history[*].type")).containsExactly("PROOF", "DISPUTE")
        assertThat(balances()).isEqualTo(mapOf(kofi.id to 100L, ama.id to -100L))
    }

    @Test
    fun `the payment of someone who has left can't be confirmed, as it would change their balance`() {
        lend(ama, kofi, 300)
        val id = pay(kofi, ama, 300)
        dispute(ama, id).ok()
        lend(kofi, ama, 300)
        send(HttpMethod.POST, kofi, "/groups/${group.id}/leave").ok()

        assertThat(details(ama, id).may()).isEmpty()
        act(ama, id, "confirm").refused(400, "FORMER_MEMBER_BALANCE")
        assertThat(balances()).isEmpty()
    }

    @Test
    fun `each of the two people is told what they may do`() {
        lend(ama, kofi, 300)
        val id = pay(kofi, ama, 300)
        assertThat(details(ama, id).may()).containsExactly("canConfirm", "canDispute")
        assertThat(details(kofi, id).may()).containsExactly("canCancel")
        assertThat(details(yaw, id).may()).isEmpty()

        dispute(ama, id).ok()
        assertThat(details(ama, id).may()).containsExactly("canConfirm")
        assertThat(details(kofi, id).may()).containsExactly("canSendProof", "canCancel")
        assertThat(details(yaw, id).may()).isEmpty()
        val listed = send(HttpMethod.GET, kofi, "/groups/${group.id}/settlements").ok().json
        assertThat(listed.read<Boolean>("$.content[0].canSendProof")).isTrue()
        assertThat(listed.read<Any?>("$.content[0].history")).isNull()

        act(ama, id, "confirm").ok()
        listOf(ama, kofi).forEach { assertThat(details(it, id).may()).isEmpty() }
    }

    @Test
    fun `a new payment to the same person closes the disputed one, for good`() {
        lend(ama, kofi, 300)
        lend(yaw, kofi, 100)
        val toYaw = pay(kofi, yaw, 100)
        dispute(yaw, toYaw).ok()
        val old = pay(kofi, ama, 300)
        dispute(ama, old).ok()

        val new = pay(kofi, ama, 300)

        assertClosed(old)
        assertThat(details(kofi, toYaw).json.read<Boolean>("$.open")).isTrue()
        act(kofi, new, "cancel").ok()
        assertClosed(old)
    }

    @Test
    fun `a dispute closes once its payer has settled up`() {
        lend(ama, kofi, 300)
        lend(yaw, kofi, 100)
        val old = pay(kofi, ama, 300)
        dispute(ama, old).ok()
        // The short plan can have Kofi pay everything to one of them
        lend(ama, yaw, 100)
        lend(yaw, ama, 400)
        val part = pay(kofi, yaw, 300)
        act(yaw, part, "confirm").ok()
        assertThat(details(kofi, old).json.read<Boolean>("$.open")).isTrue()

        act(yaw, pay(kofi, yaw, 100), "confirm").ok()

        assertClosed(old)
        assertThat(balances()).isEmpty()
    }

    @Test
    fun `the recipient is told of new proof, and the activity has it`() {
        lend(ama, kofi, 300)
        val id = pay(kofi, ama, 300)
        dispute(ama, id).ok()
        proof(kofi, id, """{"proofReference": "MOMO-9"}""").ok()

        assertThat(notices(ama, "SETTLEMENT_PROOF_SENT"))
            .containsExactly("Kofi sent new proof that USD 3.00 is paid" to "Reference: MOMO-9. Check that it arrived, then confirm it.")
        assertThat(emails(ama, "SETTLEMENT_PROOF_SENT")).isEqualTo(1)
        val entry = send(HttpMethod.GET, yaw, "/groups/${group.id}/audit-logs?resourceType=SETTLEMENT&size=1").ok().json
        assertThat(entry.read<String>("$.content[0].action")).isEqualTo("SETTLEMENT_PROOF_SENT")
        assertThat(entry.read<String>("$.content[0].before.status")).isEqualTo("DISPUTED")
        assertThat(entry.read<String>("$.content[0].after.proofReference")).isEqualTo("MOMO-9")
    }

    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun `confirming and sending new proof at the same moment, exactly one wins`(confirmFirst: Boolean) {
        val id = disputedPayment()
        val answers = atOnce(confirmFirst, { act(ama, id, "confirm") }, { proof(kofi, id) })

        assertOneWins(answers, id, if (confirmFirst) "CONFIRMED" else "PENDING")
    }

    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun `confirming and cancelling at the same moment, exactly one wins`(confirmFirst: Boolean) {
        val id = disputedPayment()
        val answers = atOnce(confirmFirst, { act(ama, id, "confirm") }, { act(kofi, id, "cancel") })

        assertOneWins(answers, id, if (confirmFirst) "CONFIRMED" else "CANCELLED")
    }

    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun `confirming the old payment and recording a new one at the same moment, exactly one wins`(confirmFirst: Boolean) {
        val id = disputedPayment()
        // Kofi owes enough for both, so only the first one being confirmed can stop the second
        lend(ama, kofi, 300)
        val answers = atOnce(confirmFirst, { act(ama, id, "confirm") }, { tryToPay(kofi, ama, 300) })

        assertOneWins(answers, id, if (confirmFirst) "CONFIRMED" else "DISPUTED")
        if (!confirmFirst) assertClosed(id)
        val payments = jdbcTemplate.queryForObject("SELECT count(*) FROM settlements WHERE group_id = ?", Int::class.java, group.id)
        assertThat(payments).isEqualTo(if (confirmFirst) 1 else 2)
    }

    @Test
    fun `disputing and cancelling at the same moment, the second is told that it has changed`() {
        lend(ama, kofi, 300)
        val id = pay(kofi, ama, 300)
        val answers = atOnce(true, { dispute(ama, id) }, { act(kofi, id, "cancel") })

        answers.first().ok()
        answers.last().refused(409, "EDIT_CONFLICT")
        assertThat(details(ama, id).json.read<String>("$.status")).isEqualTo("DISPUTED")
    }

    private fun disputedPayment(): UUID {
        lend(ama, kofi, 300)
        return pay(kofi, ama, 300).also { dispute(ama, it).ok() }
    }

    private fun assertClosed(id: UUID) {
        listOf(ama, kofi).forEach {
            val details = details(it, id)
            assertThat(details.json.read<String>("$.status")).isEqualTo("DISPUTED")
            assertThat(details.json.read<Boolean>("$.open")).isFalse()
            assertThat(details.may()).isEmpty()
        }
        act(ama, id, "confirm").refused(400, "INVALID_STATE_TRANSITION")
        listOf(act(kofi, id, "cancel"), proof(kofi, id), photo(kofi, id)).forEach { it.refused(400, "INVALID_STATE_TRANSITION") }
        assertThat(send(HttpMethod.GET, kofi, "/account/to-do").ok().json.read<List<String>>("$[*].resourceId"))
            .doesNotContain(id.toString())
    }

    /** [answers] in the order in which they got the lock. */
    private fun assertOneWins(
        answers: List<Answer>,
        id: UUID,
        status: String,
    ) {
        answers.first().ok()
        assertThat(answers.last().status).`as`(answers.last().body).isIn(400, 409)
        assertThat(answers.last().json.read<String>("$.error.message")).isNotBlank()
        assertThat(details(ama, id).json.read<String>("$.status")).isEqualTo(status)
        assertThat(balanceService.deriveBalances(group.id).values.sum()).isZero()
        val owedBefore = -(lent.sum())
        assertThat(balances()[kofi.id] ?: 0L).isEqualTo(if (status == "CONFIRMED") owedBefore + 300 else owedBefore)
    }

    /** Both wait for the group's lock, having seen the same payment, before either gets it. In the order they got it. */
    private fun atOnce(
        inOrder: Boolean,
        one: () -> Answer,
        other: () -> Answer,
    ): List<Answer> {
        val futures = mutableListOf<Future<Answer>>()
        // Not from the pool, which the two requests need
        postgresContainer.createConnection("").use { connection ->
            connection.autoCommit = false
            connection.prepareStatement("SELECT id FROM groups WHERE id = ? FOR UPDATE").use {
                it.setObject(1, group.id)
                it.executeQuery()
            }
            (if (inOrder) listOf(one, other) else listOf(other, one)).forEachIndexed { i, request ->
                futures += executor.submit<Answer> { request() }
                connection.waitForWaiting(i + 1)
            }
            connection.rollback()
        }
        return futures.map { it.get(10, TimeUnit.SECONDS) }
    }

    private fun Connection.waitForWaiting(requests: Int) {
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (System.nanoTime() < until) {
            val waiting =
                createStatement().use {
                    val result = it.executeQuery("SELECT count(DISTINCT pid) FROM pg_locks WHERE NOT granted")
                    result.next()
                    result.getInt(1)
                }
            if (waiting >= requests) return
            Thread.sleep(20)
        }
        error("$requests requests should wait for the group's lock")
    }

    private val lent = mutableListOf<Long>()

    /** [from] pays [amount] for something only [to] shares, so [to] owes it. */
    private fun lend(
        from: TestUser,
        to: TestUser,
        amount: Long,
    ) {
        lent += amount
        send(
            HttpMethod.POST,
            ama,
            "/groups/${group.id}/expenses",
            """{"title": "Dinner", "amount": $amount, "expenseDate": "$today", "payers": [{"userId":"${from.id}"}],
                "splitType": "EXACT", "splits": [{"userId":"${to.id}","amount":$amount}]}""",
        ).ok()
    }

    private fun tryToPay(
        from: TestUser,
        to: TestUser,
        amount: Long,
        reference: String = "MOMO-1",
        more: String = "",
    ) = send(
        HttpMethod.POST,
        from,
        "/groups/${group.id}/settlements",
        """{"recipientId": "${to.id}", "amount": $amount, "proofReference": "$reference"$more}""",
    )

    private fun pay(
        from: TestUser,
        to: TestUser,
        amount: Long,
        reference: String = "MOMO-1",
        more: String = "",
    ): UUID = UUID.fromString(tryToPay(from, to, amount, reference, more).ok().json.read("$.id"))

    private fun act(
        caller: TestUser,
        id: UUID,
        action: String,
        body: String? = null,
    ) = send(HttpMethod.POST, caller, "/groups/${group.id}/settlements/$id/$action", body)

    private fun dispute(
        caller: TestUser,
        id: UUID,
        reason: String = "It never arrived",
    ) = act(caller, id, "dispute", """{"reason": "$reason"}""")

    private fun proof(
        caller: TestUser,
        id: UUID,
        body: String = """{"proofReference": "MOMO-2"}""",
        key: UUID? = null,
    ) = send(HttpMethod.POST, caller, "/groups/${group.id}/settlements/$id/proof", body, key)

    private fun photo(
        caller: TestUser,
        id: UUID,
        key: UUID? = null,
    ): Answer =
        mockMvc
            .multipart("/api/v1/groups/${group.id}/settlements/$id/proof") {
                file(MockMultipartFile("settlement", "", MediaType.APPLICATION_JSON_VALUE, "{}".toByteArray()))
                file(MockMultipartFile("proof", "proof.jpg", "image/jpeg", JPEG))
                header("Authorization", caller.bearer)
                key?.let { header("Idempotency-Key", it.toString()) }
            }.andReturn()
            .response
            .toAnswer()

    private fun details(
        caller: TestUser,
        id: UUID,
    ) = send(HttpMethod.GET, caller, "/groups/${group.id}/settlements/$id").ok()

    private fun send(
        method: HttpMethod,
        caller: TestUser,
        path: String,
        body: String? = null,
        key: UUID? = null,
    ): Answer =
        mockMvc
            .request(method, "/api/v1$path") {
                header("Authorization", caller.bearer)
                key?.let { header("Idempotency-Key", it.toString()) }
                contentType = MediaType.APPLICATION_JSON
                body?.let { content = it }
            }.andReturn()
            .response
            .toAnswer()

    private fun MockHttpServletResponse.toAnswer() = Answer(status, contentAsString, getHeader("Idempotent-Replayed") == "true")

    private fun balances(): Map<UUID, Long> = balanceService.deriveBalances(group.id).filterValues { it != 0L }

    private fun notices(
        person: TestUser,
        type: String,
    ): List<Pair<String, String?>> {
        val list = send(HttpMethod.GET, person, "/notifications?groupId=${group.id}&size=100").ok().json
        return list.read<List<Map<String, Any?>>>("$.content[?(@.type == '$type')]").map { it["title"] as String to it["body"] as String? }
    }

    private fun emails(
        person: TestUser,
        type: String,
    ) = jdbcTemplate.queryForObject(
        "SELECT count(*) FROM email_outbox WHERE user_id = ? AND notification_type = ?",
        Int::class.java,
        person.id,
        type,
    )
}
