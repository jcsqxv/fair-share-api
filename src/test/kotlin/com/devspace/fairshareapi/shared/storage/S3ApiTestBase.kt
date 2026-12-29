package com.devspace.fairshareapi.shared.storage

import com.devspace.fairshareapi.expenses.repository.ExpensePhotoRepository
import com.devspace.fairshareapi.settlements.repository.SettlementRepository
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import com.devspace.fairshareapi.users.repository.UserRepository
import com.devspace.fairshareapi.users.service.FakeKeycloak
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.testcontainers.localstack.LocalStackContainer
import org.testcontainers.utility.DockerImageName
import software.amazon.awssdk.services.s3.S3Client

/** API tests against a real S3 (LocalStack), one container for every subclass; the bucket is emptied after each test. */
abstract class S3ApiTestBase : ApiSecurityTestBase() {
    companion object {
        private val localStack: LocalStackContainer =
            LocalStackContainer(DockerImageName.parse("localstack/localstack:3")).withServices("s3")

        /** For deleting an account, here so that every subclass shares one context. */
        val keycloak = FakeKeycloak()

        init {
            localStack.start()
        }

        @JvmStatic
        @DynamicPropertySource
        fun s3Properties(registry: DynamicPropertyRegistry) {
            // A host name, not the IP LocalStack reports, so uploads go through path-style addressing
            registry.add("aws.s3.endpoint") { "http://localhost:${localStack.getMappedPort(4566)}" }
            registry.add("aws.s3.region") { localStack.region }
            registry.add("aws.s3.access-key") { localStack.accessKey }
            registry.add("aws.s3.secret-key") { localStack.secretKey }
            registry.add("app.account-deletion.sign-in-url") { keycloak.url }
        }

        // Uploads are parsed to strip metadata, so samples must be real images
        val PNG = TestImages.png()
        val JPEG = TestImages.jpeg()
        val WEBP = TestImages.webp()
        val GIF = "GIF89a".toByteArray() + ByteArray(64)
    }

    @Autowired
    protected lateinit var s3Client: S3Client

    // Spies for the tests of a failed save: here, so that every subclass shares one context
    @MockitoSpyBean
    protected lateinit var expensePhotoRepositorySpy: ExpensePhotoRepository

    @MockitoSpyBean
    protected lateinit var settlementRepositorySpy: SettlementRepository

    @MockitoSpyBean
    protected lateinit var userRepositorySpy: UserRepository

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
