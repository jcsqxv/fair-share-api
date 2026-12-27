package com.devspace.fairshareapi.expenses.controller

import com.devspace.fairshareapi.expenses.repository.ExpensePhotoRepository
import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.shared.storage.S3ApiTestBase
import com.devspace.fairshareapi.shared.storage.TestImages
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
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.multipart
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import java.sql.Connection
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.sql.DataSource

/** The photos on an expense, against a real S3 (LocalStack). */
class ExpensePhotoIntegrationTest : S3ApiTestBase() {
    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var dataSource: DataSource

    @MockitoSpyBean
    private lateinit var expensePhotoRepositorySpy: ExpensePhotoRepository

    private val executor = Executors.newFixedThreadPool(2)

    // Ama is the admin; Kofi added the expense without paying; Yaw and Abena paid it; Esi only shares it
    private lateinit var ama: TestUser
    private lateinit var kofi: TestUser
    private lateinit var yaw: TestUser
    private lateinit var abena: TestUser
    private lateinit var esi: TestUser
    private lateinit var group: Group
    private lateinit var expenseId: UUID

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        kofi = createUser("Kofi")
        yaw = createUser("Yaw")
        abena = createUser("Abena")
        esi = createUser("Esi")
        group = createGroup(ama, kofi, yaw, abena, esi)
        expenseId = idOf(addExpense())
    }

    /** Repositories can't see soft-deleted expenses, and other tests' cleanup would fail on them. */
    @AfterEach
    fun tearDown() {
        executor.shutdownNow()
        jdbcTemplate.update("DELETE FROM expenses WHERE deleted_at IS NOT NULL")
    }

    @Test
    fun `a new expense has no photos`() {
        addExpense().andExpect { jsonPath("$.photos.length()") { value(0) } }
        getExpense(esi).andExpect { jsonPath("$.photos.length()") { value(0) } }
    }

    @Test
    fun `the list of expenses doesn't have the photos`() {
        addPhoto(yaw, PNG)

        mockMvc
            .get("/api/v1/groups/${group.id}/expenses") { header("Authorization", esi.bearer) }
            .andExpect {
                jsonPath("$.content[0].id") { value(expenseId.toString()) }
                listOf("photos", "receiptUrl", "payers[0].proofUrl").forEach {
                    jsonPath("$.content[0].$it") { doesNotExist() }
                }
            }
    }

    @Test
    fun `everyone who paid can add a photo, shown oldest first with who added it`() {
        addPhoto(yaw, JPEG).andExpect {
            status { isCreated() }
            header { doesNotExist("Idempotent-Replayed") }
            jsonPath("$.id") { value(expenseId.toString()) }
            jsonPath("$.photos.length()") { value(1) }
            jsonPath("$.photos[0].url", containsString("X-Amz-Signature"))
        }
        addPhoto(abena, PNG).andExpect { status { isCreated() } }
        addPhoto(kofi, WEBP).andExpect { status { isCreated() } }

        val keys = photoKeys()
        assertThat(keys).allMatch { it.startsWith("expense-photos/${group.id}/") }
        assertThat(keys.map { it.substringAfterLast('.') }).containsExactly("jpg", "png", "webp")
        assertThat(objectKeys()).containsExactlyInAnyOrderElementsOf(keys)
        getExpense(esi).andExpect {
            jsonPath("$.photos.length()") { value(3) }
            listOf(yaw, abena, kofi).forEachIndexed { index, person ->
                jsonPath("$.photos[$index].id") { value(photoIds()[index].toString()) }
                jsonPath("$.photos[$index].url", containsString(keys[index]))
                jsonPath("$.photos[$index].addedBy.id") { value(person.id.toString()) }
                jsonPath("$.photos[$index].addedBy.displayName") { value(person.user.displayName) }
                jsonPath("$.photos[$index].addedAt") { isNotEmpty() }
            }
        }
    }

    @Test
    fun `an admin can add a photo, but someone who only shares the expense or is outside the group can't`() {
        addPhoto(ama, PNG).andExpect { status { isCreated() } }

        listOf(esi, createUser("Outsider")).forEach {
            addPhoto(it, PNG).andExpect {
                status { isForbidden() }
                jsonPath("$.error.code") { value("ACCESS_DENIED") }
            }
        }

        assertThat(objectKeys()).hasSize(1)
    }

    @Test
    fun `only a JPEG, PNG or WebP of up to 5 MB is accepted, and its metadata is stripped`() {
        listOf(GIF, "hello".toByteArray()).forEach {
            addPhoto(kofi, it).andExpect {
                status { isUnsupportedMediaType() }
                jsonPath("$.error.code") { value("UNSUPPORTED_MEDIA_TYPE") }
            }
        }
        addPhoto(kofi, PNG + ByteArray(5 * 1024 * 1024)).andExpect {
            status { isContentTooLarge() }
            jsonPath("$.error.code") { value("FILE_TOO_LARGE") }
        }
        assertNothingStored()

        addPhoto(kofi, TestImages.jpegWithMetadata()).andExpect { status { isCreated() } }

        val stored = s3Client.getObjectAsBytes { it.bucket(bucket).key(photoKeys().single()) }.asByteArray()
        assertThat(String(stored, Charsets.ISO_8859_1)).doesNotContain(TestImages.LEAK)
    }

    @Test
    fun `a sixth photo is refused, and leaves nothing behind`() {
        repeat(5) { addPhoto(kofi, photo(it)).andExpect { status { isCreated() } } }

        addPhoto(kofi, photo(5)).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("PHOTO_LIMIT_REACHED") }
            jsonPath("$.error.details[0].field") { value("maximum") }
            jsonPath("$.error.details[0].message") { value("5") }
        }
        assertThat(objectKeys()).containsExactlyInAnyOrderElementsOf(photoKeys()).hasSize(5)

        removePhoto(kofi, photoIds().first()).andExpect { status { isNoContent() } }
        addPhoto(kofi, photo(5)).andExpect { status { isCreated() } }
    }

    @Test
    fun `two uploads at once can't go past the limit`() {
        repeat(4) { addPhoto(kofi, photo(it)) }

        val statuses =
            atOnce(
                { addPhoto(kofi, photo(4)) },
                { addPhoto(yaw, JPEG) },
            )

        assertThat(statuses).containsExactlyInAnyOrder(201, 400)
        assertThat(objectKeys()).containsExactlyInAnyOrderElementsOf(photoKeys()).hasSize(5)
    }

    @Test
    fun `sending a photo again with the same key adds it once, even when it was the last one allowed`() {
        repeat(4) { addPhoto(kofi, photo(it)) }
        val key = UUID.randomUUID()
        addPhoto(kofi, JPEG, key).andExpect { status { isCreated() } }

        addPhoto(kofi, JPEG, key).andExpect {
            status { isCreated() }
            header { string("Idempotent-Replayed", "true") }
            jsonPath("$.photos.length()") { value(5) }
            jsonPath("$.photos[4].url", containsString("X-Amz-Signature"))
        }

        assertThat(objectKeys()).containsExactlyInAnyOrderElementsOf(photoKeys()).hasSize(5)
    }

    @Test
    fun `the same photo sent twice at the same moment with one key is added once`() {
        val key = UUID.randomUUID()

        val statuses =
            atOnce(
                { addPhoto(kofi, PNG, key) },
                { addPhoto(kofi, PNG, key) },
            )

        assertThat(statuses).containsExactly(201, 201)
        assertThat(objectKeys()).containsExactlyElementsOf(photoKeys()).hasSize(1)
    }

    @Test
    fun `a key can't be used again for another photo or another expense`() {
        val key = UUID.randomUUID()
        addPhoto(kofi, PNG, key)
        val other = idOf(addExpense())

        addPhoto(kofi, JPEG, key).andExpect {
            status { isUnprocessableContent() }
            jsonPath("$.error.code") { value("IDEMPOTENCY_KEY_REUSED") }
        }
        addPhoto(kofi, PNG, key, expense = other).andExpect { status { isUnprocessableContent() } }

        assertThat(objectKeys()).hasSize(1)
    }

    @Test
    fun `a file that is already on the expense is refused, whoever sends it, and leaves nothing behind`() {
        addPhoto(kofi, PNG).andExpect { status { isCreated() } }

        listOf(
            addPhoto(kofi, PNG),
            addPhoto(kofi, PNG, UUID.randomUUID()),
            addPhoto(yaw, PNG),
        ).forEach {
            it.andExpect {
                status { isConflict() }
                jsonPath("$.error.code") { value("PHOTO_ALREADY_ADDED") }
                jsonPath("$.error.message") { value("This photo is already on the expense.") }
            }
        }

        assertThat(objectKeys()).containsExactlyElementsOf(photoKeys()).hasSize(1)
    }

    @Test
    fun `a full expense says that a copy is already there, not that the limit is reached`() {
        repeat(5) { addPhoto(kofi, photo(it)) }

        addPhoto(kofi, photo(2)).andExpect {
            status { isConflict() }
            jsonPath("$.error.code") { value("PHOTO_ALREADY_ADDED") }
        }
    }

    @Test
    fun `the same file sent at the same moment with different keys is added once`() {
        val statuses =
            atOnce(
                { addPhoto(kofi, PNG, UUID.randomUUID()) },
                { addPhoto(yaw, PNG, UUID.randomUUID()) },
            )

        assertThat(statuses).containsExactlyInAnyOrder(201, 409)
        assertThat(objectKeys()).containsExactlyElementsOf(photoKeys()).hasSize(1)
    }

    @Test
    fun `the same file can go on another expense, and on the same one again once it is removed`() {
        addPhoto(kofi, PNG)

        addPhoto(kofi, PNG, expense = idOf(addExpense())).andExpect { status { isCreated() } }
        removePhoto(kofi, photoIds().single()).andExpect { status { isNoContent() } }
        addPhoto(kofi, PNG).andExpect { status { isCreated() } }
    }

    @Test
    fun `a key whose photo was refused can be used for another photo`() {
        val key = UUID.randomUUID()
        addPhoto(kofi, PNG)
        addPhoto(kofi, PNG, key).andExpect { status { isConflict() } }

        addPhoto(kofi, JPEG, key).andExpect { status { isCreated() } }
    }

    @Test
    fun `a photo's fingerprint is never sent`() {
        val body = addPhoto(kofi, PNG).andReturn().response.contentAsString

        assertThat(JsonPath.read<Map<String, Any>>(body, "$.photos[0]").keys)
            .containsExactlyInAnyOrder("id", "url", "addedBy", "addedAt")
    }

    @Test
    fun `whoever added a photo can remove it, and so can an admin, but nobody else`() {
        addPhoto(yaw, PNG)
        addPhoto(abena, JPEG)
        val (yawsPhoto, abenasPhoto) = photoIds()

        // Not even whoever added the expense
        listOf(abena, kofi, esi, createUser("Outsider")).forEach {
            removePhoto(it, yawsPhoto).andExpect {
                status { isForbidden() }
                jsonPath("$.error.code") { value("ACCESS_DENIED") }
            }
        }
        assertThat(objectKeys()).hasSize(2)

        removePhoto(yaw, yawsPhoto).andExpect { status { isNoContent() } }
        assertThat(photoIds()).containsExactly(abenasPhoto)
        removePhoto(ama, abenasPhoto).andExpect { status { isNoContent() } }
        assertNothingStored()
    }

    @Test
    fun `a photo that is already gone, or is on another expense, is not found`() {
        addPhoto(yaw, PNG)
        val photo = photoIds().single()
        val other = idOf(addExpense())

        removePhoto(yaw, photo, expense = other).andExpect {
            status { isNotFound() }
            jsonPath("$.error.code") { value("PHOTO_NOT_FOUND") }
        }
        removePhoto(yaw, photo).andExpect { status { isNoContent() } }
        removePhoto(yaw, photo).andExpect {
            status { isNotFound() }
            jsonPath("$.error.code") { value("PHOTO_NOT_FOUND") }
        }
    }

    @Test
    fun `an archived group's photos can't change`() {
        addPhoto(kofi, PNG)
        jdbcTemplate.update("UPDATE groups SET status = 'ARCHIVED' WHERE id = ?", group.id)

        listOf(addPhoto(kofi, JPEG), removePhoto(kofi, photoIds().single())).forEach {
            it.andExpect {
                status { isBadRequest() }
                jsonPath("$.error.code") { value("ARCHIVED_GROUP") }
            }
        }

        assertThat(objectKeys()).containsExactlyElementsOf(photoKeys()).hasSize(1)
    }

    @Test
    fun `a deleted expense keeps its photos, but they can't change`() {
        addPhoto(kofi, PNG)
        mockMvc
            .delete("/api/v1/groups/${group.id}/expenses/$expenseId") { header("Authorization", kofi.bearer) }
            .andExpect { status { isNoContent() } }

        listOf(addPhoto(kofi, JPEG), removePhoto(kofi, photoIds().single())).forEach {
            it.andExpect {
                status { isNotFound() }
                jsonPath("$.error.code") { value("EXPENSE_NOT_FOUND") }
            }
        }

        assertThat(objectKeys()).hasSize(1)
        getExpense(esi).andExpect { jsonPath("$.photos.length()") { value(1) } }
    }

    @Test
    fun `an expense from another group is not found and nothing is stored`() {
        val otherGroup = createGroup(kofi)

        addPhoto(kofi, PNG, inGroup = otherGroup).andExpect {
            status { isNotFound() }
            jsonPath("$.error.code") { value("EXPENSE_NOT_FOUND") }
        }

        assertNothingStored()
    }

    @Test
    fun `taking a payer off the expense keeps the photos they added`() {
        addPhoto(yaw, PNG)
        addPhoto(abena, JPEG)

        mockMvc
            .put("/api/v1/groups/${group.id}/expenses/$expenseId") {
                header("Authorization", kofi.bearer)
                contentType = MediaType.APPLICATION_JSON
                content = body(payers = """[{"userId": "${abena.id}"}]""")
            }.andExpect {
                status { isOk() }
                jsonPath("$.payers.length()") { value(1) }
                jsonPath("$.photos.length()") { value(2) }
                jsonPath("$.photos[0].addedBy.id") { value(yaw.id.toString()) }
            }

        assertThat(objectKeys()).hasSize(2)
    }

    @Test
    fun `photos stay after the person who added them leaves or deletes their account`() {
        val efua = createUser("Efua")
        val kwame = createUser("Kwame")
        listOf(efua, kwame).forEach { addAdmin(it) }
        addPhoto(efua, PNG).andExpect { status { isCreated() } }
        addPhoto(kwame, JPEG).andExpect { status { isCreated() } }

        mockMvc
            .post("/api/v1/groups/${group.id}/leave") { header("Authorization", efua.bearer) }
            .andExpect { status { is2xxSuccessful() } }
        mockMvc
            .delete("/api/v1/account") { header("Authorization", kwame.bearer) }
            .andExpect { status { is2xxSuccessful() } }

        assertThat(objectKeys()).hasSize(2)
        getExpense(esi).andExpect {
            jsonPath("$.photos[0].addedBy.displayName") { value("Efua") }
            jsonPath("$.photos[1].addedBy.displayName") { value("Deleted user") }
        }
    }

    @Test
    fun `a photo that fails to save is removed from storage`() {
        doThrow(IllegalStateException("database unavailable")).whenever(expensePhotoRepositorySpy).saveAndFlush(any())

        addPhoto(kofi, PNG).andExpect { status { isInternalServerError() } }

        assertNothingStored()
    }

    @Test
    fun `an upload waits for the group's lock, then sees it was archived, and removes its file`() {
        lockGroup().use { connection ->
            val response = executor.submit<ResultActionsDsl> { addPhoto(kofi, PNG) }
            Thread.sleep(500)
            assertThat(response.isDone).`as`("the upload waits for the group's lock").isFalse()

            connection.prepareStatement("UPDATE groups SET status = 'ARCHIVED' WHERE id = ?").use {
                it.setObject(1, group.id)
                it.executeUpdate()
            }
            connection.commit()

            response.get(10, TimeUnit.SECONDS).andExpect { status { isBadRequest() } }
        }

        assertNothingStored()
    }

    @Test
    fun `adding and removing a photo is in the activity log`() {
        addPhoto(yaw, PNG)
        val id = photoIds().single().toString()
        val key = photoKeys().single()
        removePhoto(ama, photoIds().single())

        val entries =
            jdbcTemplate.queryForList(
                """
                SELECT "before"::text AS before, "after"::text AS after, actor_id FROM audit_logs
                WHERE resource_id = ? AND action = 'EXPENSE_UPDATED' ORDER BY "timestamp"
                """.trimIndent(),
                expenseId,
            )
        assertThat(entries).hasSize(2)
        assertThat(entries[0]["before"]).isNull()
        assertThat(entries[0]["after"].toString()).contains(id, key, yaw.id.toString())
        assertThat(entries[0]["actor_id"]).isEqualTo(yaw.id)
        assertThat(entries[1]["before"].toString()).contains(id, key, yaw.id.toString())
        assertThat(entries[1]["after"]).isNull()
        assertThat(entries[1]["actor_id"]).isEqualTo(ama.id)
    }

    @Test
    fun `a retry of adding an expense can still read a reply that was stored with a receipt and proof`() {
        val key = UUID.randomUUID()
        val id = idOf(addExpense(key))
        jdbcTemplate.update(
            """
            UPDATE idempotency_keys
            SET response = jsonb_set(response || '{"receiptUrl": null}', '{payers,0,proofUrl}', 'null')
            WHERE idempotency_key = ?
            """.trimIndent(),
            key,
        )

        addExpense(key).andExpect {
            status { isCreated() }
            header { string("Idempotent-Replayed", "true") }
            jsonPath("$.id") { value(id.toString()) }
            jsonPath("$.photos.length()") { value(0) }
        }
    }

    /** A different file for each [n]: what follows the image is read as part of the upload, but not stored. */
    private fun photo(n: Int): ByteArray = PNG + byteArrayOf(n.toByte())

    private fun addPhoto(
        user: TestUser,
        bytes: ByteArray,
        key: UUID? = null,
        expense: UUID = expenseId,
        inGroup: Group = group,
    ): ResultActionsDsl =
        mockMvc.multipart("/api/v1/groups/${inGroup.id}/expenses/$expense/photos") {
            file(MockMultipartFile("file", "photo", "image/png", bytes))
            header("Authorization", user.bearer)
            key?.let { header("Idempotency-Key", it.toString()) }
        }

    private fun removePhoto(
        user: TestUser,
        photo: UUID,
        expense: UUID = expenseId,
    ): ResultActionsDsl =
        mockMvc.delete("/api/v1/groups/${group.id}/expenses/$expense/photos/$photo") { header("Authorization", user.bearer) }

    private fun getExpense(user: TestUser): ResultActionsDsl =
        mockMvc.get("/api/v1/groups/${group.id}/expenses/$expenseId") { header("Authorization", user.bearer) }

    private fun body(payers: String) =
        """
        {"title": "Dinner", "amount": 900, "payers": $payers,
         "expenseDate": "${LocalDate.now()}", "splitType": "EQUAL",
         "splits": [{"userId": "${yaw.id}"}, {"userId": "${abena.id}"}, {"userId": "${esi.id}"}]}
        """.trimIndent()

    private fun addExpense(key: UUID? = null): ResultActionsDsl =
        mockMvc.post("/api/v1/groups/${group.id}/expenses") {
            header("Authorization", kofi.bearer)
            key?.let { header("Idempotency-Key", it.toString()) }
            contentType = MediaType.APPLICATION_JSON
            content = body("""[{"userId": "${yaw.id}", "amount": 600}, {"userId": "${abena.id}", "amount": 300}]""")
        }

    private fun idOf(result: ResultActionsDsl): UUID =
        UUID.fromString(
            JsonPath.read(
                result
                    .andReturn()
                    .response.contentAsString,
                "$.id",
            ),
        )

    private fun addAdmin(user: TestUser) {
        jdbcTemplate.update(
            """
            INSERT INTO group_members (id, group_id, user_id, role, status)
            VALUES (?, ?, ?, 'ADMIN', 'ACTIVE')
            """.trimIndent(),
            UUID.randomUUID(),
            group.id,
            user.id,
        )
    }

    private fun photoIds(): List<UUID> =
        jdbcTemplate
            .queryForList("SELECT id FROM expense_photos WHERE expense_id = ? ORDER BY added_at", UUID::class.java, expenseId)
            .filterNotNull()

    private fun photoKeys(): List<String> =
        jdbcTemplate
            .queryForList("SELECT photo_key FROM expense_photos WHERE expense_id = ? ORDER BY added_at", String::class.java, expenseId)
            .filterNotNull()

    private fun assertNothingStored() {
        assertThat(objectKeys()).isEmpty()
        assertThat(photoKeys()).isEmpty()
    }

    /** Runs both requests while the group is locked, so that they compete for it, and returns their statuses. */
    private fun atOnce(
        first: () -> ResultActionsDsl,
        second: () -> ResultActionsDsl,
    ): List<Int> =
        lockGroup().use { connection ->
            val responses = listOf(first, second).map { executor.submit<ResultActionsDsl> { it() } }
            Thread.sleep(500)
            assertThat(responses).noneMatch { it.isDone }
            connection.commit()
            responses.map {
                it
                    .get(10, TimeUnit.SECONDS)
                    .andReturn()
                    .response.status
            }
        }

    /** Closing the connection gives the lock back. */
    private fun lockGroup(): Connection {
        val connection = dataSource.connection
        connection.autoCommit = false
        connection.prepareStatement("SELECT id FROM groups WHERE id = ? FOR NO KEY UPDATE").use {
            it.setObject(1, group.id)
            assertThat(it.executeQuery().next()).isTrue()
        }
        return connection
    }
}
