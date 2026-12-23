package com.devspace.fairshareapi.settlements.controller

import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.shared.storage.S3ApiTestBase
import com.jayway.jsonpath.JsonPath
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.multipart
import org.springframework.test.web.servlet.post
import org.springframework.transaction.support.TransactionTemplate
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

/** Reading settlements: one at a time (FS-037) and as a list (FS-038), photo links signed on every read. */
class SettlementReadIntegrationTest : S3ApiTestBase() {
    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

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
            jdbcTemplate.update("DELETE FROM settlements WHERE payer_id IN (?, ?, ?, ?)", ama.id, kofi.id, yaw.id, esi.id)
            jdbcTemplate.update("DELETE FROM expenses WHERE group_id = ?", group.id)
        }
    }

    @Test
    fun `a member reads a settlement, with a signed link to its photo`() {
        val id = kofiPaysAmaWithPhoto()
        val key = jdbcTemplate.queryForObject("SELECT proof_key FROM settlements WHERE id = ?", String::class.java, id)!!

        val json =
            detail(yaw, id)
                .andExpect {
                    status { isOk() }
                    jsonPath("$.id") { value(id.toString()) }
                    jsonPath("$.groupId") { value(group.id.toString()) }
                    jsonPath("$.payer.displayName") { value("Kofi") }
                    jsonPath("$.recipient.displayName") { value("Ama") }
                    jsonPath("$.amount") { value(300) }
                    jsonPath("$.currency") { value("USD") }
                    jsonPath("$.status") { value("PENDING") }
                    jsonPath("$.proofType") { value("IMAGE") }
                    jsonPath("$.proofImageUrl", containsString("X-Amz-Signature"))
                    jsonPath("$.proofImageUrl", containsString(key))
                }.andReturn()
                .response.contentAsString

        // The link works: it fetches the stored photo
        val response = fetch(JsonPath.read(json, "$.proofImageUrl"))
        assertThat(response.statusCode()).isEqualTo(200)
        assertThat(response.body()).isNotEmpty()
    }

    @Test
    fun `a settlement backed by a reference has no photo link`() {
        val id = settlement(kofi, ama, proofKey = null)

        detail(ama, id).andExpect {
            status { isOk() }
            jsonPath("$.proofReference") { value("MOMO-123") }
            jsonPath("$.proofImageUrl") { value(null) }
        }
    }

    @Test
    fun `only active members can read a settlement`() {
        val id = settlement(kofi, ama)

        detail(outsider, id).andExpect { status { isForbidden() } }
        jdbcTemplate.update(
            "UPDATE group_members SET status = 'LEFT', left_at = joined_at WHERE group_id = ? AND user_id = ?",
            group.id,
            esi.id,
        )
        detail(esi, id).andExpect { status { isForbidden() } }
    }

    @Test
    fun `a settlement from another group or one that does not exist is not found`() {
        val other = createGroup(ama, kofi)
        val elsewhere = settlement(kofi, ama, inGroup = other)

        detail(ama, elsewhere).andExpect {
            status { isNotFound() }
            jsonPath("$.error.code") { value("SETTLEMENT_NOT_FOUND") }
        }
        detail(ama, UUID.randomUUID()).andExpect {
            status { isNotFound() }
            jsonPath("$.error.code") { value("SETTLEMENT_NOT_FOUND") }
        }
    }

    @Test
    fun `a stored key is never returned as it is`() {
        val id = settlement(kofi, ama, proofKey = "settlement-proofs/${group.id}/stored.jpg")

        detail(ama, id).andExpect {
            status { isOk() }
            jsonPath("$.proofImageUrl", containsString("X-Amz-Signature"))
            jsonPath("$.proofImageUrl", not("settlement-proofs/${group.id}/stored.jpg"))
        }
    }

    /** Kofi owes Ama 300 for dinner and settles it with a photo of the payment. */
    private fun kofiPaysAmaWithPhoto(): UUID {
        mockMvc
            .post("/api/v1/groups/${group.id}/expenses") {
                header("Authorization", ama.bearer)
                contentType = MediaType.APPLICATION_JSON
                content =
                    """
                    {"title": "Dinner", "amount": 600, "expenseDate": "$today",
                     "payers": [{"userId":"${ama.id}"}], "splitType": "EXACT",
                     "splits": [{"userId":"${ama.id}","amount":300}, {"userId":"${kofi.id}","amount":300}]}
                    """.trimIndent()
            }.andExpect { status { isCreated() } }
        val json =
            mockMvc
                .multipart("/api/v1/groups/${group.id}/settlements") {
                    file(
                        MockMultipartFile(
                            "settlement",
                            "",
                            MediaType.APPLICATION_JSON_VALUE,
                            """{"recipientId": "${ama.id}", "amount": 300}""".toByteArray(),
                        ),
                    )
                    file(MockMultipartFile("proof", "proof.jpg", "image/jpeg", JPEG))
                    header("Authorization", kofi.bearer)
                }.andExpect { status { isCreated() } }
                .andReturn()
                .response.contentAsString
        return UUID.fromString(JsonPath.read(json, "$.id"))
    }

    /**
     * A settlement stored directly, which is faster than building the balances behind it. With a
     * [proofKey] it is backed by a photo, otherwise by a reference.
     */
    private fun settlement(
        payer: TestUser,
        recipient: TestUser,
        status: String = "PENDING",
        proofKey: String? = null,
        createdMinutesAgo: Long = 0,
        inGroup: Group = group,
    ): UUID {
        val id = UUID.randomUUID()
        jdbcTemplate.update(
            """
            INSERT INTO settlements
                (id, group_id, payer_id, recipient_id, amount, status, proof_type, proof_key, proof_reference,
                 dispute_reason, created_at, resolved_at)
            VALUES (?, ?, ?, ?, 100, ?::varchar, ?, ?, ?,
                    CASE WHEN ?::varchar = 'DISPUTED' THEN 'test' END,
                    now() - make_interval(mins => ?),
                    CASE WHEN ?::varchar = 'PENDING' THEN NULL ELSE now() END)
            """.trimIndent(),
            id,
            inGroup.id,
            payer.id,
            recipient.id,
            status,
            if (proofKey == null) "TRANSACTION_REFERENCE" else "IMAGE",
            proofKey,
            if (proofKey == null) "MOMO-123" else null,
            status,
            createdMinutesAgo.toInt(),
            status,
        )
        return id
    }

    private fun detail(
        caller: TestUser,
        settlementId: UUID,
    ): ResultActionsDsl = mockMvc.get("/api/v1/groups/${group.id}/settlements/$settlementId") { header("Authorization", caller.bearer) }

    private fun fetch(url: String): HttpResponse<ByteArray> =
        HttpClient.newHttpClient().use {
            it.send(HttpRequest.newBuilder(URI.create(url)).GET().build(), HttpResponse.BodyHandlers.ofByteArray())
        }
}
