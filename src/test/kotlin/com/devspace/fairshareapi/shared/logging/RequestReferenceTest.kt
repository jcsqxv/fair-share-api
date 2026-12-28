package com.devspace.fairshareapi.shared.logging

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.PatternLayout
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.classic.spi.LoggingEvent
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.slf4j.MDC
import org.springframework.boot.logging.logback.StructuredLogEncoder
import org.springframework.core.env.Environment
import org.springframework.mock.env.MockEnvironment
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.io.File
import java.util.Properties

class RequestReferenceTest {
    private val context = LoggerContext().apply { mdcAdapter = MDC.getMDCAdapter() }

    @AfterEach
    fun nothingIsLeftBehind() {
        assertThat(RequestReference.current()).isNull()
    }

    @Test
    fun `a reference is two groups of four, without characters that are easily mixed up`() {
        val references = List(2_000) { RequestReference.create() }

        assertThat(references).allMatch { REFERENCE.matches(it) }.doesNotHaveDuplicates()
    }

    @Test
    fun `it is cleared after an error, and an outer one is put back`() {
        assertThrows<IllegalStateException> { RequestReference.within { error("failed") } }
        assertThat(RequestReference.current()).isNull()

        RequestReference.within("OUTR-2222") {
            RequestReference.within("NNER-3333") { assertThat(RequestReference.current()).isEqualTo("NNER-3333") }
            assertThat(RequestReference.current()).isEqualTo("OUTR-2222")
        }
    }

    @Test
    fun `work passed to another thread keeps it, and work without one gets its own each run`() {
        val seen = mutableListOf<String?>()
        val record = Runnable { seen += RequestReference.current() }

        val carried = RequestReference.within("7KQ2-MX9D") { RequestReference.carry(record) }
        Thread(carried).apply { start() }.join()
        assertThat(seen).containsExactly("7KQ2-MX9D")

        val own = RequestReference.carry(record)
        repeat(2) { Thread(own).apply { start() }.join() }
        assertThat(seen.drop(1)).hasSize(2).doesNotHaveDuplicates().allMatch { REFERENCE.matches(it!!) }
    }

    @Test
    fun `the JSON logs of the prod profile hold it as a field`() {
        context.putObject(Environment::class.java.name, MockEnvironment())
        val encoder =
            StructuredLogEncoder().apply {
                context = this@RequestReferenceTest.context
                setFormat("ecs")
                start()
            }

        val line = String(encoder.encode(event()))

        assertThat(jacksonObjectMapper().readTree(line).path("reference").asString()).isEqualTo("7KQ2-MX9D")
    }

    @Test
    fun `other logs show it on each line`() {
        val shipped = Properties().apply { File("src/main/resources/application.properties").reader().use { load(it) } }
        val layout =
            PatternLayout().apply {
                context = this@RequestReferenceTest.context
                pattern = shipped.getProperty("logging.pattern.correlation") + "%m"
                start()
            }

        assertThat(layout.doLayout(event())).isEqualTo("[7KQ2-MX9D] hello")
    }

    private fun event(): ILoggingEvent {
        val logger: Logger = context.getLogger("test")
        return RequestReference.within("7KQ2-MX9D") {
            LoggingEvent("test", logger, Level.INFO, "hello", null, null).apply { mdcPropertyMap }
        }
    }

    companion object {
        val REFERENCE = Regex("[2-9A-HJKMNP-Z]{4}-[2-9A-HJKMNP-Z]{4}")
    }
}
