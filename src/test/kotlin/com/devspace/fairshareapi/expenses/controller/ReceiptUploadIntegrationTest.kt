package com.devspace.fairshareapi.expenses.controller

import com.devspace.fairshareapi.expenses.repository.ExpenseRepository
import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.shared.storage.S3ApiTestBase
import com.jayway.jsonpath.JsonPath
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.containsString
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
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
import java.sql.Connection
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.sql.DataSource

/** Attaching, replacing and removing an expense's receipt, against a real S3 (LocalStack) (FS-027). */
class ReceiptUploadIntegrationTest : S3ApiTestBase() {
    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var dataSource: DataSource

    @MockitoSpyBean
    private lateinit var expenseRepositorySpy: ExpenseRepository

    private val executor = Executors.newSingleThreadExecutor()

    // Ama is the admin; Kofi added the expense, Yaw paid it, Esi is only a member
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
        expenseId = addExpense(by = kofi, payer = yaw)
    }

    /** Repositories can't see soft-deleted expenses, and other tests' cleanup would fail on them. */
    @AfterEach
    fun tearDown() {
        executor.shutdownNow()
        jdbcTemplate.update(
            "DELETE FROM expense_splits WHERE expense_id IN (SELECT id FROM expenses WHERE deleted_at IS NOT NULL)",
        )
        jdbcTemplate.update("DELETE FROM expenses WHERE deleted_at IS NOT NULL")
    }

    @Test
    fun `a JPEG receipt is stored under the group and returned as a presigned link`() {
        uploadReceipt(kofi, JPEG).andExpect {
            status { isOk() }
            jsonPath("$.id") { value(expenseId.toString()) }
            jsonPath("$.receiptUrl", containsString("receipts/${group.id}/"))
            jsonPath("$.receiptUrl", containsString("X-Amz-Signature"))
        }

        val keys = objectKeys()
        assertThat(keys).hasSize(1)
        assertThat(keys[0]).startsWith("receipts/${group.id}/").endsWith(".jpg")
        assertThat(storedKey()).isEqualTo(keys[0])
        getExpense(esi).andExpect { jsonPath("$.receiptUrl", containsString(keys[0])) }
    }

    @Test
    fun `PNG and WebP receipts are accepted`() {
        uploadReceipt(kofi, PNG).andExpect { status { isOk() } }
        assertThat(storedKey()).endsWith(".png")

        uploadReceipt(kofi, WEBP).andExpect { status { isOk() } }
        assertThat(storedKey()).endsWith(".webp")
    }

    @Test
    fun `the payer and an admin can attach a receipt`() {
        uploadReceipt(yaw, PNG).andExpect { status { isOk() } }
        uploadReceipt(ama, JPEG).andExpect { status { isOk() } }
        assertThat(objectKeys()).containsExactly(storedKey())
    }

    @Test
    fun `a member who neither added nor paid the expense is refused and nothing is stored`() {
        uploadReceipt(esi, PNG).andExpect {
            status { isForbidden() }
            jsonPath("$.error.code") { value("ACCESS_DENIED") }
        }
        assertNothingStored()
    }

    @Test
    fun `someone outside the group is refused and nothing is stored`() {
        uploadReceipt(createUser("Outsider"), PNG).andExpect { status { isForbidden() } }
        assertNothingStored()
    }

    @Test
    fun `a file that is not a JPEG, PNG or WebP is refused and nothing is stored`() {
        listOf(GIF, "hello".toByteArray()).forEach {
            uploadReceipt(kofi, it).andExpect {
                status { isUnsupportedMediaType() }
                jsonPath("$.error.code") { value("UNSUPPORTED_MEDIA_TYPE") }
            }
        }
        assertNothingStored()
    }

    @Test
    fun `a file over 5 MB is refused and nothing is stored`() {
        uploadReceipt(kofi, PNG + ByteArray(5 * 1024 * 1024)).andExpect {
            status { isContentTooLarge() }
            jsonPath("$.error.code") { value("FILE_TOO_LARGE") }
        }
        assertNothingStored()
    }

    @Test
    fun `an archived group's receipts can't change`() {
        uploadReceipt(kofi, PNG)
        val key = storedKey()
        jdbcTemplate.update("UPDATE groups SET status = 'ARCHIVED' WHERE id = ?", group.id)

        uploadReceipt(kofi, JPEG).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("ARCHIVED_GROUP") }
        }
        deleteReceipt(kofi).andExpect { status { isBadRequest() } }

        assertThat(objectKeys()).containsExactly(key)
        assertThat(storedKey()).isEqualTo(key)
    }

    @Test
    fun `a deleted expense, or one from another group, is not found and nothing is stored`() {
        val otherGroup = createGroup(kofi)
        mockMvc
            .multipart("/api/v1/groups/${otherGroup.id}/expenses/$expenseId/receipt") {
                file(MockMultipartFile("file", "receipt", "image/png", PNG))
                header("Authorization", kofi.bearer)
            }.andExpect { status { isNotFound() } }

        mockMvc
            .delete("/api/v1/groups/${group.id}/expenses/$expenseId") { header("Authorization", kofi.bearer) }
            .andExpect { status { isNoContent() } }
        uploadReceipt(kofi, PNG).andExpect {
            status { isNotFound() }
            jsonPath("$.error.code") { value("EXPENSE_NOT_FOUND") }
        }

        assertThat(objectKeys()).isEmpty()
    }

    @Test
    fun `replacing a receipt deletes the old image`() {
        uploadReceipt(kofi, PNG)
        val first = storedKey()

        uploadReceipt(yaw, JPEG).andExpect { status { isOk() } }

        assertThat(objectKeys()).containsExactly(storedKey())
        assertThat(objectKeys()).doesNotContain(first)
    }

    @Test
    fun `removing a receipt deletes the image`() {
        uploadReceipt(kofi, PNG)

        deleteReceipt(kofi).andExpect { status { isNoContent() } }

        assertThat(objectKeys()).isEmpty()
        assertThat(storedKey()).isNull()
        getExpense(esi).andExpect { jsonPath("$.receiptUrl") { value(null) } }
    }

    @Test
    fun `only the person who added it, the payer or an admin can remove a receipt`() {
        uploadReceipt(kofi, PNG)

        deleteReceipt(esi).andExpect { status { isForbidden() } }

        assertThat(storedKey()).isNotNull()
        assertThat(objectKeys()).hasSize(1)
    }

    @Test
    fun `when saving the key fails, the new upload is removed and the old receipt kept`() {
        uploadReceipt(kofi, PNG)
        val first = storedKey()
        doThrow(IllegalStateException("database unavailable")).whenever(expenseRepositorySpy).saveAndFlush(any())

        uploadReceipt(kofi, JPEG).andExpect { status { isInternalServerError() } }

        assertThat(objectKeys()).containsExactly(first)
        assertThat(storedKey()).isEqualTo(first)
    }

    @Test
    fun `changing a receipt is audited`() {
        uploadReceipt(kofi, PNG)
        val key = storedKey()
        deleteReceipt(ama)

        val states =
            jdbcTemplate.queryForList(
                """
                SELECT "before"::text AS before, "after"::text AS after FROM audit_logs
                WHERE resource_id = ? AND action = 'EXPENSE_UPDATED' ORDER BY "timestamp"
                """.trimIndent(),
                expenseId,
            )
        assertThat(states).hasSize(2)
        assertThat(states[0]["after"].toString()).contains(key)
        assertThat(states[1]["before"].toString()).contains(key)
    }

    @Test
    fun `an upload waits for a change in progress, then keeps both`() {
        val connection = lockGroup()
        try {
            val response = executor.submit<ResultActionsDsl> { uploadReceipt(kofi, PNG) }
            Thread.sleep(500)
            assertFalse(response.isDone, "The upload should wait for the group's lock")

            connection.prepareStatement("UPDATE expenses SET title = 'Edited' WHERE id = ?").use {
                it.setObject(1, expenseId)
                it.executeUpdate()
            }
            connection.commit()

            response.get(10, TimeUnit.SECONDS).andExpect { status { isOk() } }
        } finally {
            if (!connection.isClosed) {
                connection.rollback()
                connection.close()
            }
        }

        assertThat(storedKey()).isNotNull()
        getExpense(esi).andExpect { jsonPath("$.title") { value("Edited") } }
    }

    @Test
    fun `an upload waits, then sees the group was archived, and removes its file`() {
        val connection = lockGroup()
        try {
            val response = executor.submit<ResultActionsDsl> { uploadReceipt(kofi, PNG) }
            Thread.sleep(500)
            assertFalse(response.isDone, "The upload should wait for the group's lock")

            connection.prepareStatement("UPDATE groups SET status = 'ARCHIVED' WHERE id = ?").use {
                it.setObject(1, group.id)
                it.executeUpdate()
            }
            connection.commit()

            response.get(10, TimeUnit.SECONDS).andExpect { status { isBadRequest() } }
        } finally {
            if (!connection.isClosed) {
                connection.rollback()
                connection.close()
            }
        }

        assertNothingStored()
    }

    private fun uploadReceipt(
        user: TestUser,
        bytes: ByteArray,
    ): ResultActionsDsl =
        mockMvc.multipart("/api/v1/groups/${group.id}/expenses/$expenseId/receipt") {
            file(MockMultipartFile("file", "receipt", "image/png", bytes))
            header("Authorization", user.bearer)
        }

    private fun deleteReceipt(user: TestUser): ResultActionsDsl =
        mockMvc.delete("/api/v1/groups/${group.id}/expenses/$expenseId/receipt") { header("Authorization", user.bearer) }

    private fun getExpense(user: TestUser): ResultActionsDsl =
        mockMvc.get("/api/v1/groups/${group.id}/expenses/$expenseId") { header("Authorization", user.bearer) }

    private fun addExpense(
        by: TestUser,
        payer: TestUser,
    ): UUID {
        val body =
            mockMvc
                .post("/api/v1/groups/${group.id}/expenses") {
                    header("Authorization", by.bearer)
                    contentType = MediaType.APPLICATION_JSON
                    content =
                        """
                        {"title": "Dinner", "amount": 900, "payerId": "${payer.id}",
                         "expenseDate": "${LocalDate.now()}", "splitType": "EQUAL",
                         "splits": [{"userId": "${payer.id}"}, {"userId": "${by.id}"}]}
                        """.trimIndent()
                }.andExpect { status { isCreated() } }
                .andReturn()
                .response.contentAsString
        return UUID.fromString(JsonPath.read(body, "$.id"))
    }

    private fun storedKey(): String? =
        jdbcTemplate.queryForObject("SELECT receipt_key FROM expenses WHERE id = ?", String::class.java, expenseId)

    private fun assertNothingStored() {
        assertThat(objectKeys()).isEmpty()
        assertThat(storedKey()).isNull()
    }

    private fun lockGroup(): Connection {
        val connection = dataSource.connection
        connection.autoCommit = false
        connection.prepareStatement("SELECT id FROM groups WHERE id = ? FOR NO KEY UPDATE").use {
            it.setObject(1, group.id)
            assertTrue(it.executeQuery().next())
        }
        return connection
    }
}
