package com.devspace.fairshareapi.shared.storage

import com.devspace.fairshareapi.shared.exception.FileTooLargeException
import com.devspace.fairshareapi.shared.exception.UnsupportedFileTypeException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.mock.web.MockMultipartFile
import org.testcontainers.containers.localstack.LocalStackContainer
import org.testcontainers.containers.localstack.LocalStackContainer.Service.S3
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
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
        private const val BUCKET = "test-bucket"
        private const val PRESIGNED_URL_EXPIRY_MINS = 60L

        @Container
        @JvmStatic
        val localStack: LocalStackContainer? =
            LocalStackContainer(DockerImageName.parse("localstack/localstack:3"))
                .withServices(S3)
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
        val endpoint = localStack?.getEndpointOverride(S3)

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
        val file = MockMultipartFile("file", "receipt.jpg", "image/jpeg", ByteArray(1024))

        val key = storageService.upload(file, "receipts", groupId)

        assertThat(key).startsWith("receipts/$groupId/")
        assertThat(key).endsWith(".jpg")
    }

    @Test
    fun `upload valid PNG returns key in correct format`() {
        val groupId = UUID.randomUUID()
        val file = MockMultipartFile("file", "receipt.png", "image/png", ByteArray(1024))

        val key = storageService.upload(file, "receipts", groupId)

        assertThat(key).startsWith("receipts/$groupId/")
        assertThat(key).endsWith(".png")
    }

    @Test
    fun `upload valid WebP returns key in correct format`() {
        val groupId = UUID.randomUUID()
        val file = MockMultipartFile("file", "proof.webp", "image/webp", ByteArray(1024))

        val key = storageService.upload(file, "proofs", groupId)

        assertThat(key).startsWith("proofs/$groupId/")
        assertThat(key).endsWith(".webp")
    }

    @Test
    fun `upload oversized file throws FileTooLargeException`() {
        val groupId = UUID.randomUUID()
        val oversizedContent = ByteArray(6 * 1024 * 1024) // 6MB
        val file = MockMultipartFile("file", "large.jpg", "image/jpeg", oversizedContent)

        assertThrows<FileTooLargeException> {
            storageService.upload(file, "receipts", groupId)
        }
    }

    @Test
    fun `upload unsupported file type throws UnsupportedFileTypeException`() {
        val groupId = UUID.randomUUID()
        val file = MockMultipartFile("file", "document.pdf", "application/pdf", ByteArray(1024))

        assertThrows<UnsupportedFileTypeException> {
            storageService.upload(file, "receipts", groupId)
        }
    }

    @Test
    fun `generatePresignedUrl returns non-null URL containing the key`() {
        val groupId = UUID.randomUUID()
        val file = MockMultipartFile("file", "receipt.jpg", "image/jpeg", ByteArray(1024))
        val key = storageService.upload(file, "receipts", groupId)

        val url = storageService.generatePresignedUrl(key)

        assertThat(url).isNotBlank()
        assertThat(url).contains(key)
    }

    @Test
    fun `delete removes object from bucket`() {
        val groupId = UUID.randomUUID()
        val file = MockMultipartFile("file", "receipt.jpg", "image/jpeg", ByteArray(1024))
        val key = storageService.upload(file, "receipts", groupId)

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
}
