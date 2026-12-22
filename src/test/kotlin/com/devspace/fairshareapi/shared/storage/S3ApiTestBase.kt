package com.devspace.fairshareapi.shared.storage

import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.localstack.LocalStackContainer
import org.testcontainers.utility.DockerImageName
import software.amazon.awssdk.services.s3.S3Client

/** API tests against a real S3 (LocalStack), one container for every subclass; the bucket is emptied after each test. */
abstract class S3ApiTestBase : ApiSecurityTestBase() {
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

        val PNG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(64)
        val JPEG = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(64)
        val WEBP = "RIFF".toByteArray() + byteArrayOf(0, 0, 0, 0) + "WEBP".toByteArray() + ByteArray(64)
        val GIF = "GIF89a".toByteArray() + ByteArray(64)
    }

    @Autowired
    protected lateinit var s3Client: S3Client

    @Value($$"${aws.s3.bucket}")
    protected lateinit var bucket: String

    @BeforeEach
    fun createBucket() {
        if (s3Client.listBuckets().buckets().none { it.name() == bucket }) {
            s3Client.createBucket { it.bucket(bucket) }
        }
    }

    @AfterEach
    fun emptyBucket() {
        s3Client.listObjectsV2 { it.bucket(bucket) }.contents().forEach { obj ->
            s3Client.deleteObject { it.bucket(bucket).key(obj.key()) }
        }
    }

    protected fun objectKeys(): List<String> = s3Client.listObjectsV2 { it.bucket(bucket) }.contents().map { it.key() }
}
