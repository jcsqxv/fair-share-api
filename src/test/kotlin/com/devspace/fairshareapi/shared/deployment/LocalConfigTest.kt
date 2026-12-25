package com.devspace.fairshareapi.shared.deployment

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.core.env.AbstractEnvironment
import org.springframework.core.env.MapPropertySource
import org.springframework.core.env.PropertiesPropertySource
import java.io.File
import java.util.Properties

/**
 * Running from source with the dev profile, without extra settings. The test copy of
 * application.properties shadows the shipped one, so the shipped files are read directly, in the
 * order Spring uses: the environment, then the profile's file, then the base file.
 */
class LocalConfigTest {
    private fun shipped(name: String) = Properties().apply { File("src/main/resources/$name").reader().use { load(it) } }

    private fun dev(environment: Map<String, Any> = emptyMap()) =
        object : AbstractEnvironment() {}.apply {
            propertySources.addLast(MapPropertySource("environment", environment))
            propertySources.addLast(PropertiesPropertySource("dev", shipped("application-dev.properties")))
            propertySources.addLast(PropertiesPropertySource("base", shipped("application.properties")))
        }

    @Test
    fun `unsubscribe links point at the port the API listens on`() {
        assertThat(dev().getProperty("app.api.url")).isEqualTo("http://localhost:8086")
    }

    @Test
    fun `a different PORT moves the links with it`() {
        assertThat(dev(mapOf("PORT" to "9000")).getProperty("app.api.url")).isEqualTo("http://localhost:9000")
    }

    @Test
    fun `API_URL still wins, for an API behind a proxy`() {
        val environment = dev(mapOf("API_URL" to "https://api.fairshare.test"))

        assertThat(environment.getProperty("app.api.url")).isEqualTo("https://api.fairshare.test")
    }
}
