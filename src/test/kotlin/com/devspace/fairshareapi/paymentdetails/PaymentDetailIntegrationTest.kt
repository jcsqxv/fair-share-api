package com.devspace.fairshareapi.paymentdetails

import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.notifications.scheduler.EmailOutboxJob
import com.devspace.fairshareapi.notifications.service.EmailMessage
import com.devspace.fairshareapi.notifications.service.EmailSender
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import com.jayway.jsonpath.JsonPath
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.atLeast
import org.mockito.kotlin.verify
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** Where people get paid: only their own to change, and shown to someone else only while that person has to pay them. */
@ExtendWith(OutputCaptureExtension::class)
class PaymentDetailIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    @Autowired
    private lateinit var emailOutboxJob: EmailOutboxJob

    @MockitoBean
    private lateinit var emailSender: EmailSender

    // Kofi paid for everyone, so Ama (the admin) and Yaw owe him
    private lateinit var ama: TestUser
    private lateinit var kofi: TestUser
    private lateinit var yaw: TestUser
    private lateinit var group: Group

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        kofi = createUser("Kofi")
        yaw = createUser("Yaw")
        group = createGroup(ama, kofi, yaw)
        expense(paidBy = kofi, 900, ama, kofi, yaw)
    }

    // One's own

    @Test
    fun `they are added, listed in that order, changed and removed`() {
        assertThat(own(kofi)).isEmpty()

        val momo = add(kofi)
        val bank = add(kofi, body(kind = "BANK_ACCOUNT", service = "Ecobank", number = " GH12 ABCD-3456 ", name = "K. Mensah"))

        assertThat(own(kofi).map { it["id"] }).containsExactly(momo, bank)
        assertThat(own(kofi)[1])
            .containsEntry("kind", "BANK_ACCOUNT")
            .containsEntry("service", "Ecobank")
            .containsEntry("number", "GH12 ABCD-3456")
            .containsEntry("accountName", "K. Mensah")
            .containsEntry("changedRecently", true)

        change(kofi, momo, body(number = "024 000 0000")).andExpect {
            status { isOk() }
            jsonPath("$.number") { value("024 000 0000") }
        }
        remove(kofi, bank).andExpect { status { isNoContent() } }
        assertThat(own(kofi).map { it["number"] }).containsExactly("024 000 0000")
    }

    @ParameterizedTest
    @CsvSource(
        "service, ''",
        "service, '   '",
        "service, 'MTN\\nMoMo'",
        "service, 'MTN\\u2028MoMo'",
        "service, 41",
        "number, ''",
        "number, '  '",
        "number, '024_123'",
        "number, '024\\n123'",
        "number, 'ÀB123'",
        "number, 35",
        "accountName, ''",
        "accountName, 'Kofi\\tMensah'",
        "accountName, 81",
    )
    fun `each text is required, on one line and not too long`(
        field: String,
        value: String,
    ) {
        val text = value.toIntOrNull()?.takeIf { it in listOf(41, 35, 81) }?.let { "1".repeat(it) } ?: value
        val valid = mapOf("kind" to "MOBILE_MONEY", "service" to "MTN MoMo", "number" to NUMBER, "accountName" to NAME)
        val json = (valid + (field to text)).entries.joinToString(",", "{", "}") { """"${it.key}": "${it.value}"""" }

        send(kofi, HttpMethod.POST, PATH, json).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("VALIDATION_ERROR") }
            jsonPath("$.error.details[0].field") { value(field) }
        }
        assertThat(own(kofi)).isEmpty()
    }

    @Test
    fun `a kind that doesn't exist and a missing field are refused, and the longest texts fit`() {
        send(kofi, HttpMethod.POST, PATH, body(kind = "CARD")).andExpect { status { isBadRequest() } }
        send(kofi, HttpMethod.POST, PATH, """{"kind": "BANK_ACCOUNT", "service": "Ecobank", "number": "1"}""").andExpect {
            status { isBadRequest() }
            jsonPath("$.error.details[0].field") { value("accountName") }
        }
        add(kofi, body(service = "S".repeat(40), number = "1".repeat(34), name = "N".repeat(80)))
    }

    @Test
    fun `there are at most 5, also when two are added at the same moment`() {
        repeat(4) { add(kofi) }

        val statuses =
            Executors.newFixedThreadPool(3).use { pool ->
                pool
                    .invokeAll(List(3) { Callable { send(kofi, HttpMethod.POST, PATH, body()).andReturn().response.status } })
                    .map { it.get() }
            }

        assertThat(statuses).containsExactlyInAnyOrder(201, 400, 400)
        assertThat(own(kofi)).hasSize(5)
        send(kofi, HttpMethod.POST, PATH, body()).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("PAYMENT_DETAILS_LIMIT_REACHED") }
        }
        // Someone else's don't count
        add(ama)
    }

    @Test
    fun `someone else's can't be seen, changed or removed, and don't seem to exist`() {
        val id = add(kofi)
        val unknown = UUID.randomUUID().toString()

        assertThat(own(ama)).isEmpty()
        listOf(id, unknown).forEach {
            val answers = listOf(change(ama, it, body(number = "0")), remove(ama, it))
            answers.forEach { answer ->
                answer.andExpect {
                    status { isNotFound() }
                    jsonPath("$.error.code") { value("PAYMENT_DETAIL_NOT_FOUND") }
                }
            }
        }
        assertThat(own(kofi).single()).containsEntry("number", NUMBER)
    }

    @Test
    fun `saving without a change keeps the time and tells nobody`() {
        val id = add(kofi)
        makeOld(id)
        jdbcTemplate.update("DELETE FROM email_outbox WHERE user_id = ?", kofi.id)
        val before = own(kofi).single()
        assertThat(before).containsEntry("changedRecently", false)

        change(kofi, id, body(service = " MTN MoMo ")).andExpect { status { isOk() } }

        assertThat(own(kofi).single()).isEqualTo(before)
        assertThat(outbox(kofi)).isEmpty()

        change(kofi, id, body(name = "Someone Else"))
        assertThat(own(kofi).single()).containsEntry("changedRecently", true)
        assertThat(outbox(kofi)).hasSize(1)
    }

    // Someone else's

    @Test
    fun `who owes sees where the person who is owed gets paid`() {
        val id = add(kofi)

        val seen = see(ama, kofi).single()

        assertThat(seen)
            .containsEntry("service", "MTN MoMo")
            .containsEntry("number", NUMBER)
            .containsEntry("accountName", NAME)
            .containsEntry("changedRecently", true)
            .containsKey("changedAt")

        jdbcTemplate.update("UPDATE payment_details SET changed_at = now() - interval '6 days 23 hours' WHERE id = ?", UUID.fromString(id))
        assertThat(see(ama, kofi).single()).containsEntry("changedRecently", true)
        jdbcTemplate.update("UPDATE payment_details SET changed_at = now() - interval '7 days 1 minute' WHERE id = ?", UUID.fromString(id))
        assertThat(see(ama, kofi).single()).containsEntry("changedRecently", false)
    }

    @Test
    fun `an empty list means the person hasn't added any`() {
        assertThat(see(ama, kofi)).isEmpty()
    }

    @Test
    fun `everyone else gets the same refusal, whether there are details or not`() {
        val other = createGroup(ama, kofi, yaw)
        val esi = createUser("Esi")
        val refusals = {
            listOf(
                // Owed, or both owing, or oneself
                refusal(kofi, ama),
                refusal(ama, yaw),
                refusal(kofi, kofi),
                refusal(ama, ama),
                // Square in another group with the same people
                refusal(ama, kofi, other.id),
                // Outside the group, or no such person or group
                refusal(esi, kofi),
                refusal(ama, esi),
                refusal(ama, UUID.randomUUID()),
                refusal(ama, kofi, UUID.randomUUID()),
            )
        }
        val without = refusals()
        listOf(ama, kofi, yaw, esi).forEach { add(it) }

        assertThat((without + refusals()).toSet()).hasSize(1)
        assertThat(without.first()).contains("ACCESS_DENIED").doesNotContain(NUMBER)
    }

    @Test
    fun `a payment that waits for confirmation doesn't take it away, and a confirmed one does`() {
        add(kofi)
        val payment = settlement(from = ama, to = kofi, 300, "PENDING")
        assertThat(see(ama, kofi)).hasSize(1)

        transactionTemplate.executeWithoutResult {
            jdbcTemplate.update("UPDATE settlements SET status = 'CONFIRMED', resolved_at = now() WHERE id = ?", payment)
        }

        refusal(ama, kofi)
        assertThat(see(yaw, kofi)).hasSize(1)
    }

    @Test
    fun `it ends when either of them is no longer an active member`() {
        add(kofi)
        // People normally can't leave with a balance: the rule doesn't rely on that
        listOf(ama to "LEFT", ama to "REMOVED", kofi to "LEFT", kofi to "REMOVED").forEach { (person, status) ->
            assertThat(see(ama, kofi)).hasSize(1)
            setStatus(person, status)
            refusal(ama, kofi)
            setStatus(person, "ACTIVE")
        }
    }

    // What is told, and what is not

    @Test
    fun `changes made within a few minutes are one email, without a number, which can't be turned off`() {
        jdbcTemplate.update("UPDATE users SET activity_emails = false, reminder_emails = false WHERE id = ?", kofi.id)
        val id = add(kofi)
        change(kofi, id, body(service = "Ecobank"))
        change(kofi, id, body(service = "Ecobank", number = "0200000000"))
        remove(kofi, id)

        // Not yet: more may follow
        emailOutboxJob.run(Instant.now())
        assertThat(sentTo(kofi)).isEmpty()
        emailOutboxJob.run(Instant.now().plus(Duration.ofMinutes(5)))

        val email = sentTo(kofi).single()
        assertThat(email.subject).isEqualTo("Your payment details changed")
        assertThat(email.text).contains(
            "MTN MoMo was added.\nMTN MoMo was changed to Ecobank.\nEcobank was changed.\nEcobank was removed.\n",
            "If this wasn't you, change your password now",
        )
        assertThat(email.text + email.html).doesNotContain(NUMBER, "0200000000", NAME, "unsubscribe")
        assertThat(email.headers).isEmpty()

        // That one is gone, so the next change starts another
        add(kofi)
        assertThat(outbox(kofi).filter { it["status"] == "PENDING" }).hasSize(1)
    }

    @Test
    fun `many changes stay one short email, and it goes to the address of that moment`() {
        repeat(4) { add(kofi, body(service = "Bank $it")) }
        own(kofi).forEach { remove(kofi, it["id"] as String) }
        repeat(4) { add(kofi, body(service = "Another $it")) }
        val address = own(kofi).let { jdbcTemplate.queryForObject("SELECT email FROM users WHERE id = ?", String::class.java, kofi.id) }
        jdbcTemplate.update("UPDATE users SET email = ? WHERE id = ?", "taken-over-${kofi.id}@example.com", kofi.id)

        emailOutboxJob.run(Instant.now().plus(Duration.ofMinutes(5)))

        val email = outbox(kofi).single()
        assertThat(email["recipient"]).isEqualTo(address)
        assertThat((email["body"] as String).lines()).hasSize(11).last().isEqualTo("There were more changes after that.")
        val captor = argumentCaptor<EmailMessage>()
        verify(emailSender, atLeast(1)).send(captor.capture())
        assertThat(captor.allValues.map { it.to }).contains(address).doesNotContain("taken-over-${kofi.id}@example.com")
    }

    @Test
    fun `numbers and names on accounts are in no log, activity or notification`(output: CapturedOutput) {
        val id = add(kofi)
        change(kofi, id, body(number = "0200000000"))
        send(kofi, HttpMethod.POST, PATH, body(number = "$NUMBER!"))
        see(ama, kofi)
        refusal(kofi, ama)
        remove(kofi, id)

        listOf("audit_logs", "notifications", "email_outbox", "idempotency_keys").forEach { table ->
            listOf(NUMBER, "0200000000", NAME).forEach {
                assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM $table t WHERE t::text LIKE '%$it%'", Int::class.java))
                    .describedAs("$table: $it")
                    .isZero()
            }
        }
        assertThat(output.all).doesNotContain(NUMBER, "0200000000", NAME)
        mockMvc.get("/api/v1/groups/${group.id}/audit-logs") { header("Authorization", ama.bearer) }.andExpect {
            jsonPath("$.content[?(@.resourceType != 'EXPENSE')]") { isEmpty() }
        }
    }

    private fun body(
        kind: String = "MOBILE_MONEY",
        service: String = "MTN MoMo",
        number: String = NUMBER,
        name: String = NAME,
    ) = """{"kind": "$kind", "service": "$service", "number": "$number", "accountName": "$name"}"""

    private fun add(
        user: TestUser,
        body: String = body(),
    ): String =
        JsonPath.read(
            send(user, HttpMethod.POST, PATH, body)
                .andExpect { status { isCreated() } }
                .andReturn()
                .response.contentAsString,
            "$.id",
        )

    private fun change(
        user: TestUser,
        id: String,
        body: String,
    ) = send(user, HttpMethod.PUT, "$PATH/$id", body)

    private fun remove(
        user: TestUser,
        id: String,
    ): ResultActionsDsl = mockMvc.delete("$PATH/$id") { header("Authorization", user.bearer) }

    private fun send(
        user: TestUser,
        method: HttpMethod,
        path: String,
        body: String,
    ): ResultActionsDsl =
        mockMvc.request(method, path) {
            header("Authorization", user.bearer)
            contentType = MediaType.APPLICATION_JSON
            content = body
        }

    private fun own(user: TestUser): List<Map<String, Any?>> = list(user, PATH)

    private fun see(
        payer: TestUser,
        person: TestUser,
    ): List<Map<String, Any?>> = list(payer, "/api/v1/groups/${group.id}/members/${person.id}/payment-details")

    private fun list(
        user: TestUser,
        path: String,
    ): List<Map<String, Any?>> =
        JsonPath.read(
            mockMvc
                .get(path) { header("Authorization", user.bearer) }
                .andExpect { status { isOk() } }
                .andReturn()
                .response.contentAsString,
            "$",
        )

    private fun refusal(
        caller: TestUser,
        person: TestUser,
        groupId: UUID = group.id,
    ) = refusal(caller, person.id, groupId)

    /** The whole answer to someone who may not see them. */
    private fun refusal(
        caller: TestUser,
        personId: UUID,
        groupId: UUID = group.id,
    ): String =
        mockMvc
            .get("/api/v1/groups/$groupId/members/$personId/payment-details") { header("Authorization", caller.bearer) }
            .andExpect { status { isForbidden() } }
            .andReturn()
            .response.contentAsString

    private fun makeOld(id: String) =
        jdbcTemplate.update("UPDATE payment_details SET changed_at = now() - interval '30 days' WHERE id = ?", UUID.fromString(id))

    private fun outbox(user: TestUser): List<Map<String, Any?>> =
        jdbcTemplate.queryForList("SELECT * FROM email_outbox WHERE user_id = ? ORDER BY created_at", user.id)

    private fun sentTo(user: TestUser): List<EmailMessage> {
        val captor = argumentCaptor<EmailMessage>()
        verify(emailSender, atLeast(0)).send(captor.capture())
        return captor.allValues.filter { it.to.equals(user.user.email, ignoreCase = true) }
    }

    private fun setStatus(
        user: TestUser,
        status: String,
    ) = jdbcTemplate.update("UPDATE group_members SET status = ? WHERE group_id = ? AND user_id = ?", status, group.id, user.id)

    private fun expense(
        paidBy: TestUser,
        amount: Long,
        vararg among: TestUser,
    ) {
        val splits = among.joinToString(",") { """{"userId":"${it.id}","amount":${amount / among.size}}""" }
        mockMvc
            .post("/api/v1/groups/${group.id}/expenses") {
                header("Authorization", paidBy.bearer)
                contentType = MediaType.APPLICATION_JSON
                content =
                    """
                    {"title": "Dinner", "amount": $amount, "expenseDate": "${LocalDate.now(ZoneOffset.UTC)}",
                     "payers": [{"userId":"${paidBy.id}"}], "splitType": "EXACT", "splits": [$splits]}
                    """.trimIndent()
            }.andExpect { status { isCreated() } }
    }

    private fun settlement(
        from: TestUser,
        to: TestUser,
        amount: Long,
        status: String,
    ): UUID {
        val id = UUID.randomUUID()
        transactionTemplate.executeWithoutResult {
            jdbcTemplate.update(
                """
                INSERT INTO settlements (id, group_id, payer_id, recipient_id, amount, status, proof_type, proof_reference)
                VALUES (?, ?, ?, ?, ?, ?, 'TRANSACTION_REFERENCE', 'MOMO-1')
                """.trimIndent(),
                id,
                group.id,
                from.id,
                to.id,
                amount,
                status,
            )
        }
        return id
    }

    private companion object {
        const val PATH = "/api/v1/account/payment-details"
        const val NUMBER = "0249876543"
        const val NAME = "Kofi Boateng Mensah"
    }
}
