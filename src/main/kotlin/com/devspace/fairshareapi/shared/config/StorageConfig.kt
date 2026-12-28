package com.devspace.fairshareapi.shared.config

import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.S3Configuration
import software.amazon.awssdk.services.s3.presigner.S3Presigner
import java.net.URI

@Configuration
class StorageConfig(
    @param:Value($$"${aws.s3.region}")
    private val s3Region: String,
    @param:Value($$"${aws.s3.access-key}")
    private val s3AccessKey: String,
    @param:Value($$"${aws.s3.secret-key}")
    private val s3SecretKey: String,
    @param:Value($$"${aws.s3.endpoint:#{null}}")
    s3Endpoint: String?,
    @param:Value($$"${aws.s3.public-endpoint:#{null}}")
    s3PublicEndpoint: String?,
) {
    // Where the API reaches S3, when not AWS itself (LocalStack, Cloudflare R2); blank means AWS
    private val endpoint: URI? = s3Endpoint?.takeIf { it.isNotBlank() }?.let(URI::create)

    // Where image links point; differs when the API sees S3 under a name browsers can't reach
    private val publicEndpoint: URI? = s3PublicEndpoint?.takeIf { it.isNotBlank() }?.let(URI::create) ?: endpoint

    // With a custom endpoint the bucket goes in the path: in the host name it would be
    // fair-share-dev.localstack, which doesn't resolve. AWS itself keeps bucket-in-host addressing.
    // R2 refuses uploads sent in signed chunks, so with a custom endpoint they go in one piece.
    private fun s3Configuration(endpoint: URI?): S3Configuration =
        S3Configuration
            .builder()
            .pathStyleAccessEnabled(endpoint != null)
            .chunkedEncodingEnabled(endpoint == null)
            .build()

    @Bean
    fun s3Client(): S3Client =
        S3Client
            .builder()
            .region(Region.of(s3Region))
            .credentialsProvider(credentialsProvider())
            .serviceConfiguration(s3Configuration(endpoint))
            .apply {
                if (endpoint != null) {
                    endpointOverride(endpoint)
                    // The checksums the SDK adds by itself aren't all known to other S3 services, R2 included
                    requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
                    responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED)
                }
            }.build()

    @Bean
    fun s3Presigner(): S3Presigner =
        S3Presigner
            .builder()
            .region(Region.of(s3Region))
            .credentialsProvider(credentialsProvider())
            .serviceConfiguration(s3Configuration(publicEndpoint))
            .apply { if (publicEndpoint != null) endpointOverride(publicEndpoint) }
            .build()

    /** Static keys when both are set (LocalStack, or a host without roles); otherwise AWS's own chain. */
    internal fun credentialsProvider(): AwsCredentialsProvider =
        if (s3AccessKey.isNotBlank() && s3SecretKey.isNotBlank()) {
            StaticCredentialsProvider.create(AwsBasicCredentials.create(s3AccessKey, s3SecretKey))
        } else {
            DefaultCredentialsProvider.builder().build()
        }
}
