package com.devspace.fairshareapi.settlements.controller

import com.devspace.fairshareapi.expenses.balances.service.BalanceService
import com.devspace.fairshareapi.expenses.balances.service.DebtSimplification
import com.devspace.fairshareapi.expenses.balances.service.SimplifiedPayment
import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.groups.domain.GroupMember
import com.devspace.fairshareapi.groups.domain.MemberRole
import com.devspace.fairshareapi.groups.domain.MemberStatus
import com.devspace.fairshareapi.notifications.shown
import com.devspace.fairshareapi.settlements.repository.SettlementRepository
import com.devspace.fairshareapi.shared.storage.S3ApiTestBase
import com.jayway.jsonpath.JsonPath
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.containsString
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.multipart
import org.springframework.test.web.servlet.post
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

/** Starting a settlement, backed by a photo of the payment or a payment reference. */
class SettlementInitiateIntegrationTest : S3ApiTestBase() {
    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    @Autowired
    private lateinit var balanceService: BalanceService

    @MockitoSpyBean
    private lateinit var settlementRepositorySpy: SettlementRepository

    // A USD group: Ama is the admin; Kofi, Yaw and Esi are members
    private lateinit var ama: TestUser
    private lateinit var kofi: TestUser
    private lateinit var yaw: TestUser
    private lateinit var esi: TestUser
    private lateinit var outsider: TestUser
    private lateinit var group: Group

    private val today = LocalDate.now(ZoneOffset.UTC)

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        kofi = createUser("Kofi")
        yaw = createUser("Yaw")
        esi = createUser("Esi")
        outsider = createUser("Outsider")
        group = createGroup(ama, kofi, yaw, esi)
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
    fun `a member can settle up with a payment reference`() {
        dinner()

        withReference(kofi, body(ama, 300, reference = "MOMO-123", note = "For dinner")).andExpect {
            status { isCreated() }
            jsonPath("$.groupId") { value(group.id.toString()) }
            jsonPath("$.payer.id") { value(kofi.id.toString()) }
            jsonPath("$.payer.displayName") { value("Kofi") }
            jsonPath("$.recipient.id") { value(ama.id.toString()) }
            jsonPath("$.recipient.displayName") { value("Ama") }
            jsonPath("$.amount") { value(300) }
            jsonPath("$.currency") { value("USD") }
            jsonPath("$.status") { value("PENDING") }
            jsonPath("$.proofType") { value("TRANSACTION_REFERENCE") }
            jsonPath("$.proofReference") { value("MOMO-123") }
            jsonPath("$.proofImageUrl") { value(null) }
            jsonPath("$.note") { value("For dinner") }
            jsonPath("$.settledAt") { value(today.toString()) }
            jsonPath("$.resolvedAt") { value(null) }
        }

        assertThat(rows()).singleElement().satisfies({
            assertThat(it["status"]).isEqualTo("PENDING")
            assertThat(it["proof_reference"]).isEqualTo("MOMO-123")
            assertThat(it["proof_key"]).isNull()
        })
        // Not counted until the recipient confirms it
        assertThat(balanceService.deriveBalances(group.id)[kofi.id]).isEqualTo(-300L)
        assertThat(objectKeys()).isEmpty()
    }

    @Test
    fun `a member can settle up with a photo of the payment`() {
        dinner()

        withPhoto(kofi, body(ama, 300, reference = null)).andExpect {
            status { isCreated() }
            jsonPath("$.proofType") { value("IMAGE") }
            jsonPath("$.proofReference") { value(null) }
            jsonPath("$.proofImageUrl", containsString("settlement-proofs/${group.id}/"))
        }

        val keys = objectKeys()
        assertThat(keys).singleElement().satisfies({ assertThat(it).startsWith("settlement-proofs/${group.id}/").endsWith(".jpg") })
        assertThat(rows().single()["proof_key"]).isEqualTo(keys.single())
    }

    @Test
    fun `every payment in the simplified plan is accepted, even between people with no direct debt`() {
        // Kofi owes Ama 300 and Yaw owes Kofi 300, so the plan has Yaw pay Ama directly
        addExpense(paidBy = ama, shares = listOf(kofi to 300))
        addExpense(paidBy = kofi, shares = listOf(yaw to 300))
        val plan = DebtSimplification.simplify(balanceService.deriveBalances(group.id))
        assertThat(plan).containsExactly(SimplifiedPayment(yaw.id, ama.id, 300))

        withReference(yaw, body(ama, 300)).andExpect { status { isCreated() } }
    }

    @Test
    fun `no one can pay more than they owe`() {
        dinner()

        withReference(kofi, body(ama, 301)).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("SETTLEMENT_EXCEEDS_BALANCE") }
            jsonPath("$.error.details[0].field") { value("maximum") }
            jsonPath("$.error.details[0].message") { value("300") }
        }
        assertThat(rows()).isEmpty()
    }

    @Test
    fun `no one can be paid more than they are owed`() {
        // Kofi owes 400 in all, but Esi is owed only 100; Kofi owes Esi nothing directly beyond that
        dinner()
        addExpense(paidBy = esi, shares = listOf(kofi to 100))

        withReference(kofi, body(esi, 200)).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("SETTLEMENT_EXCEEDS_BALANCE") }
            jsonPath("$.error.details[0].message") { value("100") }
        }
        withReference(kofi, body(esi, 100)).andExpect { status { isCreated() } }
    }

    @Test
    fun `pending settlements count against the limit`() {
        // Kofi owes 400, Yaw 300; Ama is owed 600, Esi 100
        dinner()
        addExpense(paidBy = esi, shares = listOf(kofi to 100))
        withReference(yaw, body(ama, 300)).andExpect { status { isCreated() } }

        // Ama is owed 600, but Yaw's pending 300 leaves room for only 300 more
        withReference(kofi, body(ama, 400)).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.details[0].message") { value("300") }
        }
        withReference(kofi, body(ama, 300)).andExpect { status { isCreated() } }

        // Kofi owes 400, and 300 of it is already on its way to Ama
        withReference(kofi, body(esi, 101)).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.details[0].message") { value("100") }
        }
    }

    @Test
    fun `only one pending settlement at a time between the same two people`() {
        dinner()
        withReference(kofi, body(ama, 100)).andExpect { status { isCreated() } }

        withReference(kofi, body(ama, 100)).andExpect {
            status { isConflict() }
            jsonPath("$.error.code") { value("PENDING_SETTLEMENT") }
            jsonPath("$.error.message") {
                value(
                    "You already have a pending settlement with Ama in this group. Wait for it to be confirmed or cancel it.",
                )
            }
        }

        jdbcTemplate.update("UPDATE settlements SET status = 'CANCELLED', resolved_at = now() WHERE group_id = ?", group.id)
        withReference(kofi, body(ama, 100)).andExpect { status { isCreated() } }
    }

    @Test
    fun `exactly one kind of proof is required`() {
        dinner()

        listOf(body(ama, 300, reference = null), body(ama, 300, reference = "   ")).forEach {
            withReference(kofi, it).andExpect {
                status { isBadRequest() }
                jsonPath("$.error.code") { value("BUSINESS_RULE_VIOLATION") }
                jsonPath("$.error.message", containsString("Proof is required"))
            }
        }
        withPhoto(kofi, body(ama, 300, reference = "MOMO-123")).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.message", containsString("not both"))
        }
        withReference(kofi, body(ama, 300, reference = "x".repeat(201))).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("VALIDATION_ERROR") }
        }
        withReference(kofi, body(ama, 0, reference = "MOMO-123")).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("VALIDATION_ERROR") }
        }
        withReference(kofi, body(ama, 300, reference = "MOMO-123", settledAt = today.plusDays(2))).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.message", containsString("future"))
        }

        assertThat(rows()).isEmpty()
        assertThat(objectKeys()).isEmpty()
    }

    @Test
    fun `an archived group takes no settlements`() {
        dinner()
        jdbcTemplate.update("UPDATE groups SET status = 'ARCHIVED' WHERE id = ?", group.id)

        withReference(kofi, body(ama, 300)).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("ARCHIVED_GROUP") }
        }
        withPhoto(kofi, body(ama, 300, reference = null)).andExpect { jsonPath("$.error.code") { value("ARCHIVED_GROUP") } }

        assertThat(rows()).isEmpty()
        assertThat(objectKeys()).isEmpty()
    }

    @Test
    fun `only active members can settle up, and only with someone who has been in the group`() {
        dinner()
        groupMemberRepository.save(
            GroupMember(group = group, user = outsider.user, role = MemberRole.MEMBER, status = MemberStatus.INVITED),
        )

        withReference(outsider, body(ama, 300)).andExpect {
            status { isForbidden() }
            jsonPath("$.error.code") { value("ACCESS_DENIED") }
        }
        withPhoto(outsider, body(ama, 300, reference = null)).andExpect { status { isForbidden() } }
        listOf(outsider.id, UUID.randomUUID()).forEach {
            withReference(kofi, body(it, 300)).andExpect {
                status { isNotFound() }
                jsonPath("$.error.code") { value("MEMBER_NOT_FOUND") }
            }
        }
        withReference(ama, body(ama.id, 300)).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("BUSINESS_RULE_VIOLATION") }
        }

        assertThat(rows()).isEmpty()
        assertThat(objectKeys()).isEmpty()
    }

    @Test
    fun `a former member who is still owed can be paid`() {
        dinner()
        jdbcTemplate.update(
            "UPDATE group_members SET status = 'LEFT', left_at = joined_at WHERE group_id = ? AND user_id = ?",
            group.id,
            ama.id,
        )

        withReference(kofi, body(ama, 300)).andExpect { status { isCreated() } }
    }

    @Test
    fun `the recipient is told, and the settlement is audited`() {
        dinner()

        val id = idOf(withReference(kofi, body(ama, 300)))

        assertThat(
            jdbcTemplate.queryForList(
                "SELECT user_id, type, group_id, ${shown(
                    "title",
                )} AS title, ${shown("body")} AS body FROM notifications WHERE resource_id = ?",
                id,
            ),
        ).containsExactly(
            mapOf(
                "user_id" to ama.id,
                "type" to "SETTLEMENT_INITIATED",
                "group_id" to group.id,
                "title" to "Kofi paid you USD 3.00",
                // The proof, so the recipient knows what to look for
                "body" to "Reference: MOMO-123. Confirm it once you've received it, or dispute it.",
            ),
        )
        val audit =
            jdbcTemplate.queryForMap(
                """SELECT actor_id, resource_type, "after"::text AS after FROM audit_logs WHERE action = 'SETTLEMENT_INITIATED' AND resource_id = ?""",
                id,
            )
        assertThat(audit["actor_id"]).isEqualTo(kofi.id)
        assertThat(audit["resource_type"]).isEqualTo("SETTLEMENT")
        assertThat(audit["after"] as String).contains("\"amount\": 300", ama.id.toString(), "MOMO-123")
    }

    @Test
    fun `a retried request with the same key saves the settlement once`() {
        dinner()
        val key = UUID.randomUUID()

        val first = idOf(withReference(kofi, body(ama, 100), key))
        withReference(kofi, body(ama, 100), key).andExpect {
            status { isCreated() }
            header { string("Idempotent-Replayed", "true") }
            jsonPath("$.id") { value(first.toString()) }
        }

        val photoKey = UUID.randomUUID()
        val second = idOf(withPhoto(yaw, body(ama, 100, reference = null), photoKey))
        withPhoto(yaw, body(ama, 100, reference = null), photoKey).andExpect {
            status { isCreated() }
            header { string("Idempotent-Replayed", "true") }
            jsonPath("$.id") { value(second.toString()) }
            jsonPath("$.proofImageUrl", containsString("settlement-proofs/"))
        }

        assertThat(rows()).hasSize(2)
        // The retry's copy of the photo is deleted
        assertThat(objectKeys()).hasSize(1)
    }

    @Test
    fun `a settlement that fails to save leaves no photo behind`() {
        dinner()
        doThrow(IllegalStateException("database unavailable")).whenever(settlementRepositorySpy).saveAndFlush(any())

        withPhoto(kofi, body(ama, 300, reference = null)).andExpect { status { isInternalServerError() } }

        assertThat(objectKeys()).isEmpty()
    }

    /** Ama pays 900 for dinner for herself, Kofi and Yaw: each of them owes her 300. */
    private fun dinner() = addExpense(paidBy = ama, shares = listOf(ama to 300, kofi to 300, yaw to 300))

    private fun body(
        recipient: TestUser,
        amount: Long,
        reference: String? = "MOMO-123",
        note: String? = null,
        settledAt: LocalDate? = null,
    ) = body(recipient.id, amount, reference, note, settledAt)

    private fun body(
        recipientId: UUID,
        amount: Long,
        reference: String? = "MOMO-123",
        note: String? = null,
        settledAt: LocalDate? = null,
    ): String =
        listOfNotNull(
            "\"recipientId\": \"$recipientId\"",
            "\"amount\": $amount",
            reference?.let { "\"proofReference\": \"$it\"" },
            note?.let { "\"note\": \"$it\"" },
            settledAt?.let { "\"settledAt\": \"$it\"" },
        ).joinToString(", ", "{", "}")

    private fun withPhoto(
        caller: TestUser,
        json: String,
        idempotencyKey: UUID? = null,
    ): ResultActionsDsl =
        mockMvc.multipart("/api/v1/groups/${group.id}/settlements") {
            file(MockMultipartFile("settlement", "", MediaType.APPLICATION_JSON_VALUE, json.toByteArray()))
            file(MockMultipartFile("proof", "proof.jpg", "image/jpeg", JPEG))
            header("Authorization", caller.bearer)
            idempotencyKey?.let { header("Idempotency-Key", it.toString()) }
        }

    private fun withReference(
        caller: TestUser,
        json: String,
        idempotencyKey: UUID? = null,
    ): ResultActionsDsl =
        mockMvc.post("/api/v1/groups/${group.id}/settlements") {
            header("Authorization", caller.bearer)
            idempotencyKey?.let { header("Idempotency-Key", it.toString()) }
            contentType = MediaType.APPLICATION_JSON
            content = json
        }

    private fun idOf(result: ResultActionsDsl): UUID =
        UUID.fromString(
            JsonPath.read(
                result
                    .andExpect { status { isCreated() } }
                    .andReturn()
                    .response.contentAsString,
                "$.id",
            ),
        )

    private fun rows(): List<Map<String, Any?>> =
        jdbcTemplate.queryForList("SELECT status, proof_key, proof_reference FROM settlements WHERE group_id = ?", group.id)

    private fun addExpense(
        paidBy: TestUser,
        shares: List<Pair<TestUser, Long>>,
    ) {
        val splits = shares.joinToString(",") { (user, share) -> """{"userId":"${user.id}","amount":$share}""" }
        mockMvc
            .post("/api/v1/groups/${group.id}/expenses") {
                header("Authorization", ama.bearer)
                contentType = MediaType.APPLICATION_JSON
                content =
                    """
                    {"title": "Dinner", "amount": ${shares.sumOf { it.second }}, "expenseDate": "$today",
                     "payers": [{"userId":"${paidBy.id}"}], "splitType": "EXACT", "splits": [$splits]}
                    """.trimIndent()
            }.andExpect { status { isCreated() } }
    }
}
