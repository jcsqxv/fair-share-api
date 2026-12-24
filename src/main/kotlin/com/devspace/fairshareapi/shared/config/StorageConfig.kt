package com.devspace.fairshareapi.shared.config

import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.s3.S3Client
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
    private val s3Endpoint: String?,
) {
    @Bean
    fun s3Client(): S3Client =
        S3Client
            .builder()
            .region(Region.of(s3Region))
            .credentialsProvider(credentialsProvider())
            .apply { if (s3Endpoint != null) endpointOverride(URI.create(s3Endpoint)) }
            .build()

    @Bean
    fun s3Presigner(): S3Presigner =
        S3Presigner
            .builder()
            .region(Region.of(s3Region))
            .credentialsProvider(credentialsProvider())
            .apply { if (s3Endpoint != null) endpointOverride(URI.create(s3Endpoint)) }
            .build()

    /** Static keys when both are set (LocalStack, or a host without roles); otherwise AWS's own chain (FS-061). */
    internal fun credentialsProvider(): AwsCredentialsProvider =
        if (s3AccessKey.isNotBlank() && s3SecretKey.isNotBlank()) {
            StaticCredentialsProvider.create(AwsBasicCredentials.create(s3AccessKey, s3SecretKey))
        } else {
            DefaultCredentialsProvider.builder().build()
        }
}
