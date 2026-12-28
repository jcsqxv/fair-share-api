package com.devspace.fairshareapi.shared.deployment

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.io.File
import java.util.Properties

/** The dev profile keeps the console readable; SQL and security debug output are switched on when wanted. */
class DevLoggingConfigTest {
    private val dev = Properties().apply { File("src/main/resources/application-dev.properties").reader().use { load(it) } }

    @Test
    fun `SQL is not printed straight to the console, bypassing the logging setup`() {
        assertThat(dev.getProperty("spring.jpa.show-sql")).isNull()
    }

    @Test
    fun `SQL and security debug logging are off unless their variable turns them on`() {
        assertThat(dev.getProperty("logging.level.org.hibernate.SQL")).isEqualTo("\${SQL_LOG_LEVEL:info}")
        assertThat(dev.getProperty("logging.level.org.springframework.security")).isEqualTo("\${SECURITY_LOG_LEVEL:info}")
        // It logs whole addresses, which can hold an invite code or a token
        assertThat(dev.getProperty("logging.level.org.springframework.security.web.FilterChainProxy")).isEqualTo("info")
    }
}
