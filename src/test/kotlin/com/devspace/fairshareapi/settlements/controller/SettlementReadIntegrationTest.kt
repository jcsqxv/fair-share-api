package com.devspace.fairshareapi.settlements.controller

import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.shared.countQueries
import com.devspace.fairshareapi.shared.storage.S3ApiTestBase
import com.jayway.jsonpath.JsonPath
import jakarta.persistence.EntityManagerFactory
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

/** Reading settlements: one at a time and as a list, photo links signed on every read. */
class SettlementReadIntegrationTest : S3ApiTestBase() {
    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    @Autowired
    private lateinit var entityManagerFactory: EntityManagerFactory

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

    @Test
    fun `a member lists the group's settlements, newest first`() {
        val oldest = settlement(kofi, ama, status = "CONFIRMED", createdMinutesAgo = 30)
        val middle = settlement(yaw, ama, status = "CANCELLED", createdMinutesAgo = 20)
        val newest = settlement(esi, kofi, createdMinutesAgo = 10)
        settlement(kofi, ama, inGroup = createGroup(ama, kofi))

        assertThat(ids(list(yaw))).isEqualTo(listOf(newest, middle, oldest).map { it.toString() })
        list(yaw).andExpect {
            status { isOk() }
            jsonPath("$.content[0].payer.displayName") { value("Esi") }
            jsonPath("$.content[0].currency") { value("USD") }
            jsonPath("$.page.totalElements") { value(3) }
        }
    }

    @Test
    fun `the list can be filtered by one status or several`() {
        val pending = settlement(kofi, ama)
        val disputed = settlement(yaw, ama, status = "DISPUTED", createdMinutesAgo = 5)
        settlement(esi, ama, status = "CONFIRMED", createdMinutesAgo = 10)

        assertThat(ids(list(ama, "?status=PENDING"))).isEqualTo(listOf(pending.toString()))
        assertThat(ids(list(ama, "?status=PENDING&status=DISPUTED"))).isEqualTo(listOf(pending, disputed).map { it.toString() })
        list(ama, "?status=REFUNDED").andExpect { status { isBadRequest() } }
    }

    @Test
    fun `the list can be filtered to settlements involving one person`() {
        val paid = settlement(kofi, ama)
        val received = settlement(esi, kofi, status = "CONFIRMED", createdMinutesAgo = 5)
        settlement(yaw, ama, createdMinutesAgo = 10)

        assertThat(ids(list(ama, "?userId=${kofi.id}"))).isEqualTo(listOf(paid, received).map { it.toString() })
        assertThat(ids(list(ama, "?userId=${kofi.id}&status=CONFIRMED"))).isEqualTo(listOf(received.toString()))
        list(ama, "?userId=${outsider.id}").andExpect {
            status { isOk() }
            jsonPath("$.page.totalElements") { value(0) }
        }
    }

    @Test
    fun `the list is paged, at most 100 to a page, and sorts only by supported fields`() {
        (1..3).forEach { settlement(kofi, ama, status = "CONFIRMED", createdMinutesAgo = it.toLong()) }

        list(ama, "?size=2").andExpect {
            jsonPath("$.content.length()") { value(2) }
            jsonPath("$.page.size") { value(2) }
            jsonPath("$.page.totalElements") { value(3) }
            jsonPath("$.page.totalPages") { value(2) }
        }
        list(ama, "?size=2&page=1").andExpect { jsonPath("$.content.length()") { value(1) } }
        list(ama, "?size=500").andExpect { jsonPath("$.page.size") { value(100) } }
        list(ama, "?sort=amount,asc").andExpect { status { isOk() } }
        list(ama, "?sort=payerId").andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("INVALID_SORT") }
        }
    }

    @Test
    fun `only active members can list settlements`() {
        settlement(kofi, ama)

        list(outsider).andExpect { status { isForbidden() } }
    }

    @Test
    fun `every photo in the list is a signed link`() {
        settlement(kofi, ama, status = "CONFIRMED", proofKey = "settlement-proofs/${group.id}/a.jpg")
        settlement(yaw, ama, proofKey = "settlement-proofs/${group.id}/b.jpg", createdMinutesAgo = 5)

        list(ama).andExpect {
            jsonPath("$.content[0].proofImageUrl", containsString("X-Amz-Signature"))
            jsonPath("$.content[1].proofImageUrl", containsString("X-Amz-Signature"))
        }
    }

    @Test
    fun `listing takes the same number of queries however many settlements there are`() {
        repeat(3) { settlement(kofi, ama, status = "CONFIRMED", createdMinutesAgo = it.toLong()) }
        val few = queriesToList()

        val people = listOf(kofi, yaw, esi, ama)
        repeat(9) { settlement(people[it % 4], people[(it + 1) % 4], status = "CONFIRMED", createdMinutesAgo = it + 10L) }
        val many = queriesToList()

        assertThat(many).isEqualTo(few)
    }

    @Test
    fun `reading settlements takes few queries`() {
        val id = settlement(kofi, ama)
        val one =
            entityManagerFactory.run {
                detail(ama, id)
                countQueries { detail(ama, id).andExpect { status { isOk() } } }
            }
        val list = queriesToList()
        println("Queries to read: settlements $list, one settlement $one")

        assertThat(list).isLessThanOrEqualTo(5)
        // The list, and the payment's earlier proofs
        assertThat(one).isLessThanOrEqualTo(6)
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

    private fun list(
        caller: TestUser,
        query: String = "",
    ): ResultActionsDsl = mockMvc.get("/api/v1/groups/${group.id}/settlements$query") { header("Authorization", caller.bearer) }

    private fun ids(result: ResultActionsDsl): List<String> =
        JsonPath.read(
            result
                .andExpect { status { isOk() } }
                .andReturn()
                .response.contentAsString,
            "$.content[*].id",
        )

    private fun queriesToList(): Long {
        // Once first, so a one-off lookup on the first request isn't counted
        list(ama, "?size=100").andExpect { status { isOk() } }
        return entityManagerFactory.countQueries { list(ama, "?size=100").andExpect { status { isOk() } } }
    }

    private fun fetch(url: String): HttpResponse<ByteArray> =
        HttpClient.newHttpClient().use {
            it.send(HttpRequest.newBuilder(URI.create(url)).GET().build(), HttpResponse.BodyHandlers.ofByteArray())
        }
}
