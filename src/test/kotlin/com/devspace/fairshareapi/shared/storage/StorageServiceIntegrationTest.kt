package com.devspace.fairshareapi.shared.storage

import com.devspace.fairshareapi.shared.exception.FileTooLargeException
import com.devspace.fairshareapi.shared.exception.UnsupportedFileTypeException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.mock.web.MockMultipartFile
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.localstack.LocalStackContainer
import org.testcontainers.utility.DockerImageName
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.model.HeadObjectRequest
import software.amazon.awssdk.services.s3.model.NoSuchKeyException
import software.amazon.awssdk.services.s3.presigner.S3Presigner
import java.util.UUID

@Testcontainers
class StorageServiceIntegrationTest {
    companion object {
        private val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

        private const val BUCKET = "test-bucket"
        private const val PRESIGNED_URL_EXPIRY_MINS = 60L

        @Container
        @JvmStatic
        val localStack: LocalStackContainer? =
            LocalStackContainer(DockerImageName.parse("localstack/localstack:3"))
                .withServices("s3")
    }

    private lateinit var s3Client: S3Client
    private lateinit var s3Presigner: S3Presigner
    private lateinit var storageService: StorageService

    @BeforeEach
    fun setup() {
        val credentials =
            StaticCredentialsProvider.create(
                AwsBasicCredentials.create(localStack?.accessKey, localStack?.secretKey),
            )
        val region = Region.of(localStack?.region)
        val endpoint = localStack?.endpoint

        s3Client =
            S3Client
                .builder()
                .endpointOverride(endpoint)
                .region(region)
                .credentialsProvider(credentials)
                .build()

        s3Presigner =
            S3Presigner
                .builder()
                .endpointOverride(endpoint)
                .region(region)
                .credentialsProvider(credentials)
                .build()

        s3Client.createBucket { it.bucket(BUCKET) }

        storageService = StorageService(s3Client, s3Presigner, BUCKET, PRESIGNED_URL_EXPIRY_MINS)
    }

    @AfterEach
    fun teardown() {
        val objects = s3Client.listObjects { it.bucket(BUCKET) }.contents()
        objects.forEach { obj ->
            s3Client.deleteObject { it.bucket(BUCKET).key(obj.key()) }
        }
        s3Client.deleteBucket { it.bucket(BUCKET) }
    }

    @Test
    fun `upload valid JPEG returns key in correct format`() {
        val groupId = UUID.randomUUID()
        val file = MockMultipartFile("file", "photo.jpg", "image/jpeg", jpegBytes())

        val key = storageService.upload(file, ImageKind.EXPENSE_PHOTO, groupId)

        assertThat(key).startsWith("expense-photos/$groupId/")
        assertThat(key).endsWith(".jpg")
    }

    @Test
    fun `upload valid PNG returns key in correct format`() {
        val groupId = UUID.randomUUID()
        val file = MockMultipartFile("file", "photo.png", "image/png", pngBytes())

        val key = storageService.upload(file, ImageKind.EXPENSE_PHOTO, groupId)

        assertThat(key).startsWith("expense-photos/$groupId/")
        assertThat(key).endsWith(".png")
    }

    @Test
    fun `upload valid WebP returns key in correct format`() {
        val groupId = UUID.randomUUID()
        val file = MockMultipartFile("file", "proof.webp", "image/webp", webpBytes())

        val key = storageService.upload(file, ImageKind.EXPENSE_PHOTO, groupId)

        assertThat(key).startsWith("expense-photos/$groupId/")
        assertThat(key).endsWith(".webp")
    }

    @Test
    fun `an avatar is stored under avatars and its owner's ID`() {
        val userId = UUID.randomUUID()
        val file = MockMultipartFile("file", "me.png", "image/png", pngBytes())

        val key = storageService.upload(file, ImageKind.AVATAR, userId)

        assertThat(key).startsWith("avatars/$userId/")
        assertThat(key).endsWith(".png")
    }

    @Test
    fun `upload oversized file throws FileTooLargeException`() {
        val groupId = UUID.randomUUID()
        val oversizedContent = ByteArray(6 * 1024 * 1024) // 6MB
        val file = MockMultipartFile("file", "large.jpg", "image/jpeg", oversizedContent)

        assertThrows<FileTooLargeException> {
            storageService.upload(file, ImageKind.EXPENSE_PHOTO, groupId)
        }
    }

    @Test
    fun `upload unsupported file type throws UnsupportedFileTypeException`() {
        val groupId = UUID.randomUUID()
        val file = MockMultipartFile("file", "document.pdf", "application/pdf", ByteArray(1024))

        assertThrows<UnsupportedFileTypeException> {
            storageService.upload(file, ImageKind.EXPENSE_PHOTO, groupId)
        }
    }

    @Test
    fun `generatePresignedUrl returns non-null URL containing the key`() {
        val groupId = UUID.randomUUID()
        val file = MockMultipartFile("file", "photo.jpg", "image/jpeg", jpegBytes())
        val key = storageService.upload(file, ImageKind.EXPENSE_PHOTO, groupId)

        val url = storageService.generatePresignedUrl(key)

        assertThat(url).isNotBlank()
        assertThat(url).contains(key)
    }

    @Test
    fun `delete removes object from bucket`() {
        val groupId = UUID.randomUUID()
        val file = MockMultipartFile("file", "photo.jpg", "image/jpeg", jpegBytes())
        val key = storageService.upload(file, ImageKind.EXPENSE_PHOTO, groupId)

        storageService.delete(key)

        assertThrows<NoSuchKeyException> {
            s3Client.headObject(
                HeadObjectRequest
                    .builder()
                    .bucket(BUCKET)
                    .key(key)
                    .build(),
            )
        }
    }

    @Test
    fun `upload rejects HTML declared as image png`() {
        val html = "<!DOCTYPE html><html><script>alert(document.cookie)</script></html>".toByteArray()
        val file = MockMultipartFile("file", "avatar.png", "image/png", html)

        assertThrows<UnsupportedFileTypeException> {
            storageService.upload(file, ImageKind.EXPENSE_PHOTO, UUID.randomUUID())
        }
        assertBucketEmpty()
    }

    @Test
    fun `upload rejects PDF declared as image png`() {
        val pdf = "%PDF-1.7\n%\u00e2\u00e3\n1 0 obj\n<<>>\nendobj\n".toByteArray() + ByteArray(512)
        val file = MockMultipartFile("file", "photo.png", "image/png", pdf)

        assertThrows<UnsupportedFileTypeException> {
            storageService.upload(file, ImageKind.EXPENSE_PHOTO, UUID.randomUUID())
        }
        assertBucketEmpty()
    }

    @Test
    fun `upload rejects an empty file`() {
        val file = MockMultipartFile("file", "empty.png", "image/png", ByteArray(0))

        assertThrows<UnsupportedFileTypeException> {
            storageService.upload(file, ImageKind.EXPENSE_PHOTO, UUID.randomUUID())
        }
        assertBucketEmpty()
    }

    @Test
    fun `upload rejects a file truncated inside the PNG signature`() {
        val file = MockMultipartFile("file", "cut.png", "image/png", PNG_SIGNATURE.copyOf(4))

        assertThrows<UnsupportedFileTypeException> {
            storageService.upload(file, ImageKind.EXPENSE_PHOTO, UUID.randomUUID())
        }
        assertBucketEmpty()
    }

    @Test
    fun `upload rejects a RIFF header without the WEBP marker`() {
        val truncated = "RIFF".toByteArray() + byteArrayOf(0x24, 0, 0, 0)
        val wave = "RIFF".toByteArray() + byteArrayOf(0x24, 0, 0, 0) + "WAVE".toByteArray() + ByteArray(64)

        listOf(truncated, wave).forEach { content ->
            val file = MockMultipartFile("file", "proof.webp", "image/webp", content)
            assertThrows<UnsupportedFileTypeException> {
                storageService.upload(file, ImageKind.EXPENSE_PHOTO, UUID.randomUUID())
            }
        }
        assertBucketEmpty()
    }

    @Test
    fun `upload takes extension and content type from the detected type, not the request`() {
        val groupId = UUID.randomUUID()
        val pngDeclaredAsJpeg = MockMultipartFile("file", "photo.jpg", "image/jpeg", pngBytes())
        val jpegWithoutType = MockMultipartFile("file", "photo.bin", "application/octet-stream", jpegBytes())
        val webpWithoutType = MockMultipartFile("file", "photo", null, webpBytes())

        val pngKey = storageService.upload(pngDeclaredAsJpeg, ImageKind.EXPENSE_PHOTO, groupId)
        val jpegKey = storageService.upload(jpegWithoutType, ImageKind.EXPENSE_PHOTO, groupId)
        val webpKey = storageService.upload(webpWithoutType, ImageKind.EXPENSE_PHOTO, groupId)

        assertThat(pngKey).endsWith(".png")
        assertThat(storedContentType(pngKey)).isEqualTo("image/png")
        assertThat(jpegKey).endsWith(".jpg")
        assertThat(storedContentType(jpegKey)).isEqualTo("image/jpeg")
        assertThat(webpKey).endsWith(".webp")
        assertThat(storedContentType(webpKey)).isEqualTo("image/webp")
    }

    @Test
    fun `stored images keep no GPS position or other metadata`() {
        val groupId = UUID.randomUUID()
        val uploads =
            mapOf(
                "image/jpeg" to TestImages.jpegWithMetadata(),
                "image/png" to TestImages.pngWithMetadata(),
                "image/webp" to TestImages.webpWithMetadata(),
            )

        uploads.forEach { (type, bytes) ->
            val key = storageService.upload(MockMultipartFile("file", "photo", type, bytes), ImageKind.EXPENSE_PHOTO, groupId)

            val stored = storedBytes(key)
            assertThat(String(stored, Charsets.ISO_8859_1)).doesNotContain(TestImages.LEAK)
            assertThat(stored.size).isLessThan(bytes.size)
        }
    }

    @Test
    fun `a damaged image is refused and nothing is stored`() {
        val jpeg = TestImages.jpeg()
        val file = MockMultipartFile("file", "cut.jpg", "image/jpeg", jpeg.copyOf(jpeg.size / 2))

        val ex = assertThrows<UnsupportedFileTypeException> { storageService.upload(file, ImageKind.EXPENSE_PHOTO, UUID.randomUUID()) }

        assertThat(ex.message).isEqualTo("The file is damaged or not a valid JPEG, PNG or WebP image.")
        assertBucketEmpty()
    }

    @Test
    fun `upload checks size before content`() {
        val oversizedHtml = "<html>".toByteArray() + ByteArray(6 * 1024 * 1024)
        val file = MockMultipartFile("file", "big.html", "text/html", oversizedHtml)

        assertThrows<FileTooLargeException> {
            storageService.upload(file, ImageKind.EXPENSE_PHOTO, UUID.randomUUID())
        }
    }

    // Uploads are parsed to strip metadata, so samples must be real images
    private fun jpegBytes(): ByteArray = TestImages.jpeg()

    private fun pngBytes(): ByteArray = TestImages.png()

    private fun webpBytes(): ByteArray = TestImages.webp()

    private fun storedBytes(key: String): ByteArray = s3Client.getObjectAsBytes { it.bucket(BUCKET).key(key) }.asByteArray()

    private fun storedContentType(key: String): String = s3Client.headObject { it.bucket(BUCKET).key(key) }.contentType()

    private fun assertBucketEmpty() {
        assertThat(s3Client.listObjects { it.bucket(BUCKET) }.contents()).isEmpty()
    }
}
