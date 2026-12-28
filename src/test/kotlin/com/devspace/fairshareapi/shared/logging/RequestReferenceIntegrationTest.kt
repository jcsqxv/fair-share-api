package com.devspace.fairshareapi.shared.logging

import com.devspace.fairshareapi.groups.service.GroupService
import com.devspace.fairshareapi.shared.logging.RequestReferenceTest.Companion.REFERENCE
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.kotlin.any
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.whenever
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.core.task.AsyncTaskExecutor
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler
import org.springframework.scheduling.support.PeriodicTrigger
import org.springframework.security.oauth2.jwt.BadJwtException
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import tools.jackson.databind.JsonNode
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.net.Socket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** On a real server: every answer has a reference, the log lines carry it, and no line holds a secret. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = ["app.rate-limit.join-per-hour=1"])
@ExtendWith(OutputCaptureExtension::class)
class RequestReferenceIntegrationTest : ApiSecurityTestBase() {
    @LocalServerPort
    private var port: Int = 0

    @Autowired
    private lateinit var scheduler: ThreadPoolTaskScheduler

    @Autowired
    @Qualifier("applicationTaskExecutor")
    private lateinit var executor: AsyncTaskExecutor

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @MockitoSpyBean
    private lateinit var groupService: GroupService

    @Test
    fun `every answer has its own reference, also a 401, 403 and 429, and only the header has it`() {
        val kofi = createUser("Kofi")
        val strangers = createGroup(createUser("Ama"))

        val answers =
            listOf(
                200 to send("GET", "/api/v1/groups", kofi.bearer),
                401 to send("GET", "/api/v1/groups"),
                403 to send("GET", "/api/v1/groups/${strangers.id}/audit-logs", kofi.bearer),
                404 to send("GET", "/api/v1/nowhere", kofi.bearer),
                404 to send("POST", "/api/v1/groups/join", kofi.bearer, """{"code": "WRONG"}"""),
                429 to send("POST", "/api/v1/groups/join", kofi.bearer, """{"code": "WRONG"}"""),
            )

        answers.forEach { (status, answer) ->
            assertThat(answer.statusCode()).`as`(answer.body()).isEqualTo(status)
            assertThat(reference(answer)).matches(REFERENCE.pattern)
            if (status != 200) assertThat(error(answer).has("reference")).`as`("$status").isFalse()
        }
        assertThat(answers.map { reference(it.second) }).doesNotHaveDuplicates()
    }

    @Test
    fun `a reference the client sends is ignored`(output: CapturedOutput) {
        val answer = send("GET", "/api/v1/groups", headers = mapOf(RequestReference.HEADER to "FAKE-FAKE"))

        assertThat(answer.headers().allValues(RequestReference.HEADER)).hasSize(1).doesNotContain("FAKE-FAKE")
        assertThat(output.all).doesNotContain("FAKE-FAKE")
    }

    @Test
    fun `an unexpected error gives its reference in the body, and the log line has it`(output: CapturedOutput) {
        val kofi = createUser("Kofi")
        val marker = "broken-${UUID.randomUUID()}"
        doThrow(IllegalStateException(marker)).whenever(groupService).getGroup(any())

        val answer = send("GET", "/api/v1/groups/${UUID.randomUUID()}", kofi.bearer)

        assertUnexpected(answer, marker, output)
    }

    @Test
    fun `an unexpected error before sign-in is checked is a 500 with a reference too`(output: CapturedOutput) {
        val marker = "database-down-${UUID.randomUUID()}"
        whenever(jwtDecoder.decode(marker)).thenThrow(IllegalStateException(marker))

        val answer = send("GET", "/api/v1/groups", "Bearer $marker", headers = mapOf("Origin" to "http://localhost:3000"))

        assertUnexpected(answer, marker, output)
        // So the web app can read it
        assertThat(answer.headers().firstValue("Access-Control-Allow-Origin")).hasValue("http://localhost:3000")
    }

    @Test
    fun `each run of a scheduled job has a reference of its own`() {
        val seen = CopyOnWriteArrayList<String?>()
        val twice = CountDownLatch(2)
        val job =
            scheduler.schedule(
                {
                    seen += RequestReference.current()
                    twice.countDown()
                },
                PeriodicTrigger(Duration.ofMillis(20)),
            )!!

        assertThat(twice.await(10, TimeUnit.SECONDS)).isTrue()
        job.cancel(false)

        assertThat(seen).allMatch { it != null && REFERENCE.matches(it) }.doesNotHaveDuplicates()
    }

    @Test
    fun `work a request hands to the task executor keeps its reference`() {
        val seen = RequestReference.within("7KQ2-MX9D") { executor.submitCompletable<String?> { RequestReference.current() } }

        assertThat(seen.get(10, TimeUnit.SECONDS)).isEqualTo("7KQ2-MX9D")
    }

    @Test
    fun `no log line holds a token, an invite code or an address with one`(output: CapturedOutput) {
        val kofi = createUser("Kofi")
        val secret = "secret${UUID.randomUUID().toString().replace("-", "")}"
        whenever(jwtDecoder.decode(secret)).thenThrow(BadJwtException("bad signature"))

        send("GET", "/api/v1/groups", "Bearer $secret")
        send("GET", "/api/v1/invites/$secret", kofi.bearer)
        send("GET", "/api/v1/invite/$secret", kofi.bearer)
        send("DELETE", "/api/v1/invites/$secret", kofi.bearer)
        send("POST", "/api/v1/groups/join", kofi.bearer, """{"code": "$secret"}""")
        send("POST", "/api/v1/groups/join", kofi.bearer, """{"code": "$secret""")
        send("POST", "/api/v1/email/unsubscribe?token=$secret")
        // Addresses that Java's own client refuses to send
        assertThat(sendRaw("POST /api/v1/email/unsubscribe?token=$secret%zz")).contains(" 400 ").contains(RequestReference.HEADER)
        assertThat(sendRaw("GET /api/v1/groups?access_token=$secret%zz")).contains(" 40")
        assertThat(sendRaw("GET /api/v1/invites/$secret|")).contains(" 400 ")
        assertThat(sendRaw("GET /api/v1/invites/$secret;a=b//")).contains(" 40")

        LoggerFactory.getLogger(javaClass).info("the end of the log")
        assertThat(output.all).contains("the end of the log").doesNotContain(secret)
    }

    @Test
    fun `a database error doesn't quote the row, which can hold a title or a note`() {
        val note = "private-note-${UUID.randomUUID()}"

        val failure =
            runCatching { jdbcTemplate.update("INSERT INTO groups (id, name) VALUES (?, ?)", UUID.randomUUID(), note) }
                .exceptionOrNull()

        assertThat(failure).isInstanceOf(DataAccessException::class.java)
        assertThat(failure!!.stackTraceToString()).contains("null value in column").doesNotContain(note)
    }

    private fun assertUnexpected(
        answer: HttpResponse<String>,
        marker: String,
        output: CapturedOutput,
    ) {
        assertThat(answer.statusCode()).isEqualTo(500)
        assertThat(error(answer).path("code").asString()).isEqualTo("INTERNAL_SERVER_ERROR")
        assertThat(error(answer).path("reference").asString()).isEqualTo(reference(answer)).matches(REFERENCE.pattern)
        val lines = output.all.lines().filter { marker in it && " ERROR " in it }
        assertThat(lines).isNotEmpty().allMatch { "[${reference(answer)}]" in it }
    }

    private fun reference(answer: HttpResponse<String>): String = answer.headers().firstValue(RequestReference.HEADER).orElse("")

    private fun error(answer: HttpResponse<String>): JsonNode = jacksonObjectMapper().readTree(answer.body()).path("error")

    private fun send(
        method: String,
        path: String,
        bearer: String? = null,
        body: String? = null,
        headers: Map<String, String> = emptyMap(),
    ): HttpResponse<String> {
        val request =
            HttpRequest
                .newBuilder(URI.create("http://127.0.0.1:$port$path"))
                .header("Content-Type", "application/json")
                .method(method, body?.let(HttpRequest.BodyPublishers::ofString) ?: HttpRequest.BodyPublishers.noBody())
        bearer?.let { request.header("Authorization", it) }
        headers.forEach(request::header)
        return HttpClient.newHttpClient().use { it.send(request.build(), HttpResponse.BodyHandlers.ofString()) }
    }

    private fun sendRaw(requestLine: String): String =
        Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 10_000
            socket.getOutputStream().write(
                "$requestLine HTTP/1.1\r\nHost: localhost\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(),
            )
            socket.getInputStream().readAllBytes().decodeToString()
        }
}
