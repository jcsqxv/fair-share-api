package com.devspace.fairshareapi.shared.config

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider

/** S3 uses static keys only when both are set, and otherwise AWS's own chain: env keys or a role (FS-061). */
class StorageConfigTest {
    @Test
    fun `both keys set gives static credentials`() {
        val provider = StorageConfig("us-east-1", "key", "secret", null).credentialsProvider()

        assertThat(provider).isInstanceOf(StaticCredentialsProvider::class.java)
        assertThat(provider.resolveCredentials().accessKeyId()).isEqualTo("key")
    }

    @Test
    fun `no keys gives the default chain, so the host's role is used`() {
        listOf("" to "", " " to " ", "key" to "").forEach { (key, secret) ->
            assertThat(StorageConfig("us-east-1", key, secret, null).credentialsProvider())
                .`as`("'$key'/'$secret'")
                .isInstanceOf(DefaultCredentialsProvider::class.java)
        }
    }
}
