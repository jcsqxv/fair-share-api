package com.devspace.fairshareapi.shared.config

import com.sun.net.httpserver.HttpServer
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.core.sync.RequestBody
import java.net.InetAddress
import java.net.InetSocketAddress
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** S3 credentials, and how the S3 client and image links address the bucket. */
class StorageConfigTest {
    private val bucket = "fair-share-dev"
    private val key = "avatars/owner/photo.png"

    private fun config(
        endpoint: String? = null,
        publicEndpoint: String? = null,
    ) = StorageConfig("us-east-1", "key", "secret", endpoint, publicEndpoint)

    private fun clientUrl(config: StorageConfig): String =
        config.s3Client().use { client ->
            client.utilities().getUrl { it.bucket(bucket).key(key) }.toString()
        }

    private fun linkUrl(config: StorageConfig): String =
        config.s3Presigner().use { presigner ->
            presigner
                .presignGetObject {
                    it.getObjectRequest { req -> req.bucket(bucket).key(key) }.signatureDuration(Duration.ofMinutes(5))
                }.url()
                .toString()
        }

    @Test
    fun `both keys set gives static credentials`() {
        val provider = StorageConfig("us-east-1", "key", "secret", null, null).credentialsProvider()

        assertThat(provider).isInstanceOf(StaticCredentialsProvider::class.java)
        assertThat(provider.resolveCredentials().accessKeyId()).isEqualTo("key")
    }

    @Test
    fun `no keys gives the default chain, so the host's role is used`() {
        listOf("" to "", " " to " ", "key" to "").forEach { (key, secret) ->
            assertThat(StorageConfig("us-east-1", key, secret, null, null).credentialsProvider())
                .`as`("'$key'/'$secret'")
                .isInstanceOf(DefaultCredentialsProvider::class.java)
        }
    }

    @Test
    fun `with a host name endpoint the client puts the bucket in the path, not the host`() {
        // Bucket-in-host would be fair-share-dev.localstack, which doesn't resolve
        assertThat(clientUrl(config(endpoint = "http://localstack:4566")))
            .isEqualTo("http://localstack:4566/$bucket/$key")
    }

    @Test
    fun `with a host name endpoint image links put the bucket in the path`() {
        assertThat(linkUrl(config(endpoint = "http://localhost:4566")))
            .startsWith("http://localhost:4566/$bucket/$key?")
    }

    @Test
    fun `image links use the public endpoint when one is set`() {
        // Inside compose the API reaches localstack:4566, but a browser on the host can't
        assertThat(linkUrl(config(endpoint = "http://localstack:4566", publicEndpoint = "http://127.0.0.1:4566")))
            .startsWith("http://127.0.0.1:4566/$bucket/$key?")
    }

    @Test
    fun `blank endpoints count as unset`() {
        assertThat(linkUrl(config(endpoint = "http://localhost:4566", publicEndpoint = " ")))
            .startsWith("http://localhost:4566/$bucket/$key?")
        assertThat(clientUrl(config(endpoint = "")))
            .isEqualTo("https://$bucket.s3.amazonaws.com/$key")
    }

    @Test
    fun `without an endpoint real AWS addressing is unchanged`() {
        assertThat(clientUrl(config())).isEqualTo("https://$bucket.s3.amazonaws.com/$key")
        assertThat(linkUrl(config())).startsWith("https://$bucket.s3.amazonaws.com/$key?")
    }

    @Test
    fun `with an endpoint an upload is one plain request, as Cloudflare R2 needs`() {
        val received = CompletableFuture<Pair<Map<String, String>, ByteArray>>()
        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.createContext("/") { exchange ->
            val headers = exchange.requestHeaders.entries.associate { it.key.lowercase() to it.value.joinToString() }
            received.complete(headers to exchange.requestBody.readBytes())
            exchange.sendResponseHeaders(200, -1)
            exchange.close()
        }
        server.start()
        try {
            val photo = ByteArray(300_000) { it.toByte() }
            StorageConfig("auto", "key", "secret", "http://localhost:${server.address.port}", null).s3Client().use { client ->
                client.putObject({ it.bucket(bucket).key(key).contentType("image/png") }, RequestBody.fromBytes(photo))
            }

            val (headers, body) = received.get(5, TimeUnit.SECONDS)
            assertThat(body).isEqualTo(photo)
            assertThat(headers["content-length"]).isEqualTo("300000")
            assertThat(headers["authorization"]).contains("/auto/s3/aws4_request")
            // No chunks with their own signatures, and no checksum that R2 may not know
            assertThat(headers["x-amz-content-sha256"]).doesNotContain("STREAMING")
            assertThat(headers["content-encoding"].orEmpty()).doesNotContain("aws-chunked")
            assertThat(headers.keys).noneMatch {
                it.startsWith("x-amz-checksum") || it == "x-amz-trailer" ||
                    it == "x-amz-sdk-checksum-algorithm"
            }
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `image links for Cloudflare R2 ask for no checksum`() {
        val endpoint = "https://account.r2.cloudflarestorage.com"
        assertThat(linkUrl(StorageConfig("auto", "key", "secret", endpoint, null)))
            .startsWith("$endpoint/$bucket/$key?")
            .doesNotContainIgnoringCase("checksum")
    }
}
