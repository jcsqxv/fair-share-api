package com.devspace.fairshareapi.shared.storage

import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.UUID

/** On a real server, since only it parses multipart bodies: one it can't read is the caller's mistake. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class MalformedUploadIntegrationTest : ApiSecurityTestBase() {
    @LocalServerPort
    var port: Int = 0

    private fun upload(
        path: String,
        contentType: String,
        body: String,
    ): HttpResponse<String> {
        val caller = createUser("Ama")
        return HttpClient.newHttpClient().send(
            HttpRequest
                .newBuilder(URI.create("http://127.0.0.1:$port$path"))
                .header("Authorization", caller.bearer)
                .header("Content-Type", contentType)
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build(),
            HttpResponse.BodyHandlers.ofString(),
        )
    }

    private val cutShort =
        "--XB\r\nContent-Disposition: form-data; name=\"file\"; filename=\"a.png\"\r\nContent-Type: image/png\r\n\r\nabc"

    @Test
    fun `a body cut short is a 400 on every upload`() {
        val group = UUID.randomUUID()
        val expense = UUID.randomUUID()
        listOf(
            "/api/v1/account/avatar",
            "/api/v1/groups/$group/expenses/$expense/receipt",
            "/api/v1/groups/$group/expenses/$expense/payers/${UUID.randomUUID()}/proof",
        ).forEach { path ->
            val response = upload(path, "multipart/form-data; boundary=XB", cutShort)
            assertThat(response.statusCode()).`as`("$path: ${response.body()}").isEqualTo(400)
            assertThat(response.body()).contains("INVALID_UPLOAD")
        }
    }

    @Test
    fun `a multipart body with no boundary is a 400`() {
        val response = upload("/api/v1/account/avatar", "multipart/form-data", "x")
        assertThat(response.statusCode()).`as`(response.body()).isEqualTo(400)
        assertThat(response.body()).contains("INVALID_UPLOAD")
    }
}
