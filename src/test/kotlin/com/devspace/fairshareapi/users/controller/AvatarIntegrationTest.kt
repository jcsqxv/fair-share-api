package com.devspace.fairshareapi.users.controller

import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import com.devspace.fairshareapi.users.repository.UserRepository
import com.jayway.jsonpath.JsonPath
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.hasItem
import org.hamcrest.Matchers.startsWith
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.multipart
import org.springframework.test.web.servlet.patch
import org.springframework.test.web.servlet.post
import org.testcontainers.localstack.LocalStackContainer
import org.testcontainers.utility.DockerImageName
import software.amazon.awssdk.services.s3.S3Client

/** Avatar upload and delete against a real S3 (LocalStack), with keys stored and links presigned (FS-057). */
class AvatarIntegrationTest : ApiSecurityTestBase() {
    companion object {
        private val localStack: LocalStackContainer =
            LocalStackContainer(DockerImageName.parse("localstack/localstack:3")).withServices("s3")

        init {
            localStack.start()
        }

        @JvmStatic
        @DynamicPropertySource
        fun s3Properties(registry: DynamicPropertyRegistry) {
            registry.add("aws.s3.endpoint") { localStack.endpoint.toString() }
            registry.add("aws.s3.region") { localStack.region }
            registry.add("aws.s3.access-key") { localStack.accessKey }
            registry.add("aws.s3.secret-key") { localStack.secretKey }
        }

        private val PNG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(64)
        private val JPEG = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(64)
        private val WEBP = "RIFF".toByteArray() + byteArrayOf(0, 0, 0, 0) + "WEBP".toByteArray() + ByteArray(64)
        private val GIF = "GIF89a".toByteArray() + ByteArray(64)
    }

    @Autowired
    private lateinit var s3Client: S3Client

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @MockitoSpyBean
    private lateinit var userRepositorySpy: UserRepository

    @Value($$"${aws.s3.bucket}")
    private lateinit var bucket: String

    private lateinit var ama: TestUser

    @BeforeEach
    fun setUp() {
        if (s3Client.listBuckets().buckets().none { it.name() == bucket }) {
            s3Client.createBucket { it.bucket(bucket) }
        }
        ama = createUser("Ama")
    }

    @AfterEach
    fun emptyBucket() {
        s3Client.listObjectsV2 { it.bucket(bucket) }.contents().forEach { obj ->
            s3Client.deleteObject { it.bucket(bucket).key(obj.key()) }
        }
    }

    @Test
    fun `a PNG avatar is stored under the user's key and returned as a presigned link`() {
        uploadAvatar(ama, PNG).andExpect {
            status { isOk() }
            jsonPath("$.avatarUrl", containsString("avatars/${ama.id}/"))
            jsonPath("$.avatarUrl", containsString("X-Amz-Signature"))
        }

        val keys = objectKeys()
        assertThat(keys).hasSize(1)
        assertThat(keys[0]).startsWith("avatars/${ama.id}/").endsWith(".png")
        assertThat(storedKey(ama)).isEqualTo(keys[0])
    }

    @Test
    fun `JPEG and WebP avatars are accepted`() {
        uploadAvatar(ama, JPEG).andExpect { status { isOk() } }
        assertThat(storedKey(ama)).endsWith(".jpg")

        uploadAvatar(ama, WEBP).andExpect { status { isOk() } }
        assertThat(storedKey(ama)).endsWith(".webp")
    }

    @Test
    fun `replacing an avatar deletes the old image`() {
        uploadAvatar(ama, PNG)
        val first = storedKey(ama)

        uploadAvatar(ama, JPEG).andExpect { status { isOk() } }

        assertThat(objectKeys()).containsExactly(storedKey(ama))
        assertThat(objectKeys()).doesNotContain(first)
    }

    @Test
    fun `deleting an avatar removes the image`() {
        uploadAvatar(ama, PNG)

        mockMvc
            .delete("/api/v1/account/avatar") { header("Authorization", ama.bearer) }
            .andExpect { status { isNoContent() } }

        assertThat(objectKeys()).isEmpty()
        assertThat(storedKey(ama)).isNull()
        account(ama).andExpect { jsonPath("$.avatarUrl") { value(null) } }
    }

    @Test
    fun `without an upload the sign-in provider's picture is shown, and an upload replaces it`() {
        val picture = "https://lh3.googleusercontent.com/a/ama-photo"
        setProviderPicture(ama, picture)
        account(ama).andExpect { jsonPath("$.avatarUrl") { value(picture) } }

        uploadAvatar(ama, PNG)
        account(ama).andExpect { jsonPath("$.avatarUrl", containsString("avatars/${ama.id}/")) }

        mockMvc.delete("/api/v1/account/avatar") { header("Authorization", ama.bearer) }
        account(ama).andExpect { jsonPath("$.avatarUrl") { value(picture) } }
    }

    @Test
    fun `a file that is not a JPEG, PNG or WebP is refused and nothing is stored`() {
        listOf(GIF, "hello".toByteArray()).forEach {
            uploadAvatar(ama, it).andExpect {
                status { isUnsupportedMediaType() }
                jsonPath("$.error.code") { value("UNSUPPORTED_MEDIA_TYPE") }
            }
        }
        assertThat(objectKeys()).isEmpty()
        assertThat(storedKey(ama)).isNull()
    }

    @Test
    fun `a file over 5 MB is refused and nothing is stored`() {
        uploadAvatar(ama, PNG + ByteArray(5 * 1024 * 1024)).andExpect {
            status { isContentTooLarge() }
            jsonPath("$.error.code") { value("FILE_TOO_LARGE") }
        }
        assertThat(objectKeys()).isEmpty()
    }

    @Test
    fun `when saving the key fails, the new upload is removed and the old avatar kept`() {
        uploadAvatar(ama, PNG)
        val first = storedKey(ama)
        doThrow(IllegalStateException("database unavailable")).whenever(userRepositorySpy).saveAndFlush(any())

        uploadAvatar(ama, JPEG).andExpect { status { isInternalServerError() } }

        assertThat(objectKeys()).containsExactly(first)
        assertThat(storedKey(ama)).isEqualTo(first)
    }

    @Test
    fun `an avatar link can no longer be set through the account update`() {
        mockMvc
            .patch("/api/v1/account") {
                header("Authorization", ama.bearer)
                contentType = MediaType.APPLICATION_JSON
                content = """{"avatarUrl": "https://tracker.example/pixel.png"}"""
            }.andExpect {
                status { isOk() }
                jsonPath("$.avatarUrl") { value(null) }
            }
        assertThat(storedKey(ama)).isNull()
    }

    @Test
    fun `group members, the group's creator and invites show the presigned link`() {
        val kofi = createUser("Kofi")
        val group = createGroup(ama, kofi)
        uploadAvatar(ama, PNG)
        val key = storedKey(ama)!!

        mockMvc
            .get("/api/v1/groups/${group.id}/members") { header("Authorization", kofi.bearer) }
            .andExpect {
                status { isOk() }
                jsonPath("$[?(@.userId == '${ama.id}')].avatarUrl", hasItem(containsString(key)))
            }
        mockMvc
            .get("/api/v1/groups/${group.id}") { header("Authorization", kofi.bearer) }
            .andExpect { jsonPath("$.createdBy.avatarUrl", containsString("X-Amz-Signature")) }

        mockMvc
            .post("/api/v1/groups/${group.id}/invites/activate") {
                header("Authorization", ama.bearer)
                contentType = MediaType.APPLICATION_JSON
                content = """{"duration": "ONE_DAY"}"""
            }.andExpect {
                status { isOk() }
                jsonPath("$.createdBy.avatarUrl", containsString(key))
            }
    }

    @Test
    fun `the stored key itself is never returned on its own`() {
        uploadAvatar(ama, PNG)

        val body =
            account(ama)
                .andExpect {
                    jsonPath("$.avatarUrl", startsWith("http"))
                    jsonPath("$.avatarKey") { doesNotExist() }
                }.andReturn()
                .response.contentAsString
        assertThat(JsonPath.read<String>(body, "$.avatarUrl")).isNotEqualTo(storedKey(ama))
    }

    private fun uploadAvatar(
        user: TestUser,
        bytes: ByteArray,
    ): ResultActionsDsl =
        mockMvc.multipart("/api/v1/account/avatar") {
            file(MockMultipartFile("file", "avatar", "image/png", bytes))
            header("Authorization", user.bearer)
        }

    private fun account(user: TestUser): ResultActionsDsl = mockMvc.get("/api/v1/account") { header("Authorization", user.bearer) }

    private fun objectKeys(): List<String> = s3Client.listObjectsV2 { it.bucket(bucket) }.contents().map { it.key() }

    private fun storedKey(user: TestUser): String? =
        jdbcTemplate.queryForObject("SELECT avatar_key FROM users WHERE id = ?", String::class.java, user.id)

    private fun setProviderPicture(
        user: TestUser,
        url: String,
    ) {
        jdbcTemplate.update("UPDATE users SET provider_avatar_url = ? WHERE id = ?", url, user.id)
    }
}
