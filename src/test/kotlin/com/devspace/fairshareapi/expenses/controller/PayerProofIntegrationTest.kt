package com.devspace.fairshareapi.expenses.controller

import com.devspace.fairshareapi.expenses.repository.ExpensePayerRepository
import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.shared.storage.S3ApiTestBase
import com.devspace.fairshareapi.shared.storage.TestImages
import com.jayway.jsonpath.JsonPath
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.everyItem
import org.hamcrest.Matchers.nullValue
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
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.multipart
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import java.time.LocalDate
import java.util.UUID

/** Each payer's optional proof of what they paid towards an expense, against a real S3 (LocalStack) (FS-068). */
class PayerProofIntegrationTest : S3ApiTestBase() {
    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @MockitoSpyBean
    private lateinit var expensePayerRepositorySpy: ExpensePayerRepository

    // Ama is the admin; Kofi added the expense and paid 600, Yaw paid 300; Esi only shares it
    private lateinit var ama: TestUser
    private lateinit var kofi: TestUser
    private lateinit var yaw: TestUser
    private lateinit var esi: TestUser
    private lateinit var group: Group
    private lateinit var expenseId: UUID

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        kofi = createUser("Kofi")
        yaw = createUser("Yaw")
        esi = createUser("Esi")
        group = createGroup(ama, kofi, yaw, esi)
        expenseId = addExpense()
    }

    /** Repositories can't see soft-deleted expenses, and other tests' cleanup would fail on them. */
    @AfterEach
    fun tearDown() {
        jdbcTemplate.update("DELETE FROM expenses WHERE deleted_at IS NOT NULL")
    }

    @Test
    fun `a payer can attach proof of what they paid, shown as a presigned link`() {
        uploadProof(yaw, forPayer = yaw, bytes = JPEG).andExpect {
            status { isOk() }
            jsonPath("$.id") { value(expenseId.toString()) }
            jsonPath("$.payers[?(@.userId == '${yaw.id}')].proofUrl", contains(containsString("payment-proofs/${group.id}/")))
            jsonPath("$.payers[?(@.userId == '${kofi.id}')].proofUrl", contains(nullValue()))
            jsonPath("$.receiptUrl") { value(null) }
        }

        val keys = objectKeys()
        assertThat(keys).hasSize(1)
        assertThat(keys[0]).startsWith("payment-proofs/${group.id}/").endsWith(".jpg")
        assertThat(proofKey(yaw)).isEqualTo(keys[0])
        getExpense(esi).andExpect {
            jsonPath("$.payers[?(@.userId == '${yaw.id}')].proofUrl", contains(containsString(keys[0])))
        }
    }

    @Test
    fun `replacing a proof deletes the old image, and removing it deletes the image`() {
        uploadProof(yaw, forPayer = yaw, bytes = PNG)
        val first = proofKey(yaw)

        uploadProof(yaw, forPayer = yaw, bytes = WEBP).andExpect { status { isOk() } }
        assertThat(objectKeys()).containsExactly(proofKey(yaw))
        assertThat(objectKeys()).doesNotContain(first)

        removeProof(yaw, forPayer = yaw).andExpect { status { isNoContent() } }
        assertThat(objectKeys()).isEmpty()
        assertThat(proofKey(yaw)).isNull()
    }

    @Test
    fun `an admin can change another payer's proof`() {
        uploadProof(ama, forPayer = yaw, bytes = PNG).andExpect { status { isOk() } }
        assertThat(proofKey(yaw)).isNotNull()

        removeProof(ama, forPayer = yaw).andExpect { status { isNoContent() } }
        assertThat(objectKeys()).isEmpty()
    }

    @Test
    fun `nobody else can change a payer's proof, not even whoever added the expense, and nothing is stored`() {
        listOf(kofi, esi, createUser("Outsider")).forEach {
            uploadProof(it, forPayer = yaw, bytes = PNG).andExpect {
                status { isForbidden() }
                jsonPath("$.error.code") { value("ACCESS_DENIED") }
            }
        }
        assertThat(objectKeys()).isEmpty()

        uploadProof(yaw, forPayer = yaw, bytes = PNG)
        removeProof(kofi, forPayer = yaw).andExpect { status { isForbidden() } }
        assertThat(proofKey(yaw)).isNotNull()
    }

    @Test
    fun `someone who didn't pay, or an expense that is gone, is not found and nothing is stored`() {
        uploadProof(ama, forPayer = esi, bytes = PNG).andExpect {
            status { isNotFound() }
            jsonPath("$.error.code") { value("PAYER_NOT_FOUND") }
        }
        uploadProof(ama, forPayer = yaw, bytes = PNG, expense = UUID.randomUUID()).andExpect {
            status { isNotFound() }
            jsonPath("$.error.code") { value("EXPENSE_NOT_FOUND") }
        }
        mockMvc
            .delete("/api/v1/groups/${group.id}/expenses/$expenseId") { header("Authorization", kofi.bearer) }
            .andExpect { status { isNoContent() } }
        uploadProof(yaw, forPayer = yaw, bytes = PNG).andExpect {
            status { isNotFound() }
            jsonPath("$.error.code") { value("EXPENSE_NOT_FOUND") }
        }

        assertThat(objectKeys()).isEmpty()
    }

    @Test
    fun `an archived group's proofs can't change`() {
        uploadProof(yaw, forPayer = yaw, bytes = PNG)
        val key = proofKey(yaw)
        jdbcTemplate.update("UPDATE groups SET status = 'ARCHIVED' WHERE id = ?", group.id)

        uploadProof(yaw, forPayer = yaw, bytes = JPEG).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("ARCHIVED_GROUP") }
        }
        removeProof(yaw, forPayer = yaw).andExpect { status { isBadRequest() } }

        assertThat(objectKeys()).containsExactly(key)
    }

    @Test
    fun `only images are accepted, and their metadata is stripped`() {
        listOf(GIF, "hello".toByteArray()).forEach {
            uploadProof(yaw, forPayer = yaw, bytes = it).andExpect { status { isUnsupportedMediaType() } }
        }
        assertThat(objectKeys()).isEmpty()

        uploadProof(yaw, forPayer = yaw, bytes = TestImages.jpegWithMetadata()).andExpect { status { isOk() } }

        val stored = s3Client.getObjectAsBytes { it.bucket(bucket).key(proofKey(yaw)) }.asByteArray()
        assertThat(String(stored, Charsets.ISO_8859_1)).doesNotContain(TestImages.LEAK)
    }

    @Test
    fun `an edit that changes what a payer paid keeps their proof`() {
        uploadProof(yaw, forPayer = yaw, bytes = PNG)
        val key = proofKey(yaw)

        edit(payers = """[{"userId": "${kofi.id}", "amount": 500}, {"userId": "${yaw.id}", "amount": 400}]""")
            .andExpect {
                status { isOk() }
                jsonPath("$.payers[?(@.userId == '${yaw.id}')].proofUrl", contains(containsString(key!!)))
            }

        assertThat(proofKey(yaw)).isEqualTo(key)
        assertThat(objectKeys()).containsExactly(key)
    }

    @Test
    fun `an edit that removes a payer deletes their proof, and keeps everyone else's`() {
        uploadProof(yaw, forPayer = yaw, bytes = PNG)
        uploadProof(kofi, forPayer = kofi, bytes = JPEG)
        val kofiKey = proofKey(kofi)

        edit(payers = """[{"userId": "${kofi.id}"}]""").andExpect { status { isOk() } }

        assertThat(objectKeys()).containsExactly(kofiKey)
        assertThat(proofKey(kofi)).isEqualTo(kofiKey)
    }

    @Test
    fun `an edit that fails keeps every proof`() {
        uploadProof(yaw, forPayer = yaw, bytes = PNG)
        val key = proofKey(yaw)
        doThrow(IllegalStateException("database unavailable")).whenever(expensePayerRepositorySpy).saveAll(any<List<Nothing>>())

        edit(payers = """[{"userId": "${kofi.id}"}]""").andExpect { status { isInternalServerError() } }

        assertThat(objectKeys()).containsExactly(key)
        assertThat(proofKey(yaw)).isEqualTo(key)
    }

    @Test
    fun `deleting the expense keeps the proofs`() {
        uploadProof(yaw, forPayer = yaw, bytes = PNG)

        mockMvc
            .delete("/api/v1/groups/${group.id}/expenses/$expenseId") { header("Authorization", kofi.bearer) }
            .andExpect { status { isNoContent() } }

        assertThat(objectKeys()).hasSize(1)
    }

    @Test
    fun `the list shows each payer's proof`() {
        uploadProof(yaw, forPayer = yaw, bytes = PNG)

        mockMvc
            .get("/api/v1/groups/${group.id}/expenses") { header("Authorization", esi.bearer) }
            .andExpect {
                status { isOk() }
                jsonPath("$.content[0].payers[?(@.userId == '${yaw.id}')].proofUrl", contains(containsString("payment-proofs/")))
                jsonPath("$.content[0].payers[?(@.userId == '${kofi.id}')].proofUrl", everyItem(nullValue()))
            }
    }

    @Test
    fun `changing a proof is audited`() {
        uploadProof(yaw, forPayer = yaw, bytes = PNG)
        val key = proofKey(yaw)
        removeProof(ama, forPayer = yaw)

        val states =
            jdbcTemplate.queryForList(
                """
                SELECT "before"::text AS before, "after"::text AS after, actor_id FROM audit_logs
                WHERE resource_id = ? AND action = 'EXPENSE_UPDATED' ORDER BY "timestamp"
                """.trimIndent(),
                expenseId,
            )
        assertThat(states).hasSize(2)
        assertThat(states[0]["after"].toString()).contains(key).contains(yaw.id.toString())
        assertThat(states[1]["before"].toString()).contains(key)
        assertThat(states[1]["actor_id"]).isEqualTo(ama.id)
    }

    private fun uploadProof(
        caller: TestUser,
        forPayer: TestUser,
        bytes: ByteArray,
        expense: UUID = expenseId,
    ): ResultActionsDsl =
        mockMvc.multipart("/api/v1/groups/${group.id}/expenses/$expense/payers/${forPayer.id}/proof") {
            file(MockMultipartFile("file", "proof", "image/png", bytes))
            header("Authorization", caller.bearer)
        }

    private fun removeProof(
        caller: TestUser,
        forPayer: TestUser,
    ): ResultActionsDsl =
        mockMvc.delete("/api/v1/groups/${group.id}/expenses/$expenseId/payers/${forPayer.id}/proof") {
            header("Authorization", caller.bearer)
        }

    private fun getExpense(caller: TestUser): ResultActionsDsl =
        mockMvc.get("/api/v1/groups/${group.id}/expenses/$expenseId") { header("Authorization", caller.bearer) }

    private fun body(payers: String) =
        """
        {"title": "Dinner", "amount": 900, "payers": $payers,
         "expenseDate": "${LocalDate.now()}", "splitType": "EQUAL",
         "splits": [{"userId": "${kofi.id}"}, {"userId": "${yaw.id}"}, {"userId": "${esi.id}"}]}
        """.trimIndent()

    private fun addExpense(): UUID {
        val response =
            mockMvc
                .post("/api/v1/groups/${group.id}/expenses") {
                    header("Authorization", kofi.bearer)
                    contentType = MediaType.APPLICATION_JSON
                    content = body("""[{"userId": "${kofi.id}", "amount": 600}, {"userId": "${yaw.id}", "amount": 300}]""")
                }.andExpect { status { isCreated() } }
                .andReturn()
                .response.contentAsString
        return UUID.fromString(JsonPath.read(response, "$.id"))
    }

    private fun edit(payers: String): ResultActionsDsl =
        mockMvc.put("/api/v1/groups/${group.id}/expenses/$expenseId") {
            header("Authorization", kofi.bearer)
            contentType = MediaType.APPLICATION_JSON
            content = body(payers)
        }

    private fun proofKey(payer: TestUser): String? =
        jdbcTemplate
            .queryForList(
                "SELECT proof_key FROM expense_payers WHERE expense_id = ? AND user_id = ?",
                String::class.java,
                expenseId,
                payer.id,
            ).singleOrNull()
}
