package com.devspace.fairshareapi.shared.exception

import com.devspace.fairshareapi.groups.service.GroupService
import com.devspace.fairshareapi.users.security.KnownTokens
import com.devspace.fairshareapi.users.service.IdentitySyncService
import org.hamcrest.Matchers.containsString
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.core.annotation.Order
import org.springframework.http.MediaType
import org.springframework.mock.web.MockMultipartFile
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
import org.springframework.security.web.SecurityFilterChain
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.multipart
import org.springframework.test.web.servlet.post
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RequestPart
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MaxUploadSizeExceededException
import org.springframework.web.multipart.MultipartException
import org.springframework.web.multipart.MultipartFile
import java.time.LocalDate
import java.util.UUID

/** Errors Spring raises before a controller runs: unreadable bodies, unknown paths, wrong methods and so on. */
@WebMvcTest(controllers = [RequestErrorHandlingTest.TestController::class])
@Import(
    GlobalExceptionHandler::class,
    KnownTokens::class,
    RequestErrorHandlingTest.TestSecurityConfig::class,
    // Spring Boot 4.2 no longer scans controllers nested in test classes.
    RequestErrorHandlingTest.TestController::class,
)
@ExtendWith(OutputCaptureExtension::class)
class RequestErrorHandlingTest {
    @Autowired
    lateinit var mockMvc: MockMvc

    @MockitoBean
    lateinit var groupService: GroupService

    @MockitoBean
    lateinit var identitySyncService: IdentitySyncService

    enum class Kind { EQUAL, EXACT }

    data class Item(
        val amount: Long,
    )

    data class Body(
        val name: String,
        val count: Int,
        val kind: Kind,
        val id: UUID,
        val day: LocalDate,
        val items: List<Item> = emptyList(),
    )

    @RestController
    @RequestMapping("/test")
    class TestController {
        @PostMapping("/body")
        fun body(
            @RequestBody body: Body,
        ): String = body.name

        @GetMapping("/json", produces = [MediaType.APPLICATION_JSON_VALUE])
        fun json(): Map<String, String> = mapOf("ok" to "yes")

        @GetMapping("/param")
        fun param(
            @RequestParam page: Int,
        ): Int = page

        @GetMapping("/path/{id}")
        fun path(
            @PathVariable id: UUID,
        ): String = id.toString()

        @PostMapping("/upload")
        fun upload(
            @RequestPart file: MultipartFile,
        ): String = file.originalFilename ?: ""

        @PostMapping("/too-large")
        fun tooLarge(): String = throw MaxUploadSizeExceededException(5L * 1024 * 1024)

        // What the server raises for a multipart body it can't read
        @PostMapping("/unreadable-upload")
        fun unreadableUpload(): String = throw MultipartException("Failed to parse multipart servlet request")
    }

    @TestConfiguration
    @EnableWebSecurity
    class TestSecurityConfig {
        @Bean
        @Order(1)
        fun testSecurityFilterChain(http: HttpSecurity): SecurityFilterChain =
            http
                .securityMatcher("/test/**")
                .csrf { it.disable() }
                .authorizeHttpRequests { it.anyRequest().permitAll() }
                .build()
    }

    private val valid =
        mapOf(
            "name" to "\"Dinner\"",
            "count" to "3",
            "kind" to "\"EQUAL\"",
            "id" to "\"123e4567-e89b-12d3-a456-426614174000\"",
            "day" to "\"2026-12-22\"",
            "items" to """[{"amount": 1}, {"amount": 2}]""",
        )

    /** A valid body with [changes] applied: a null value leaves the field out. */
    private fun bodyWith(vararg changes: Pair<String, String?>): String {
        val fields = valid.toMutableMap()
        changes.forEach { (key, value) -> if (value == null) fields.remove(key) else fields[key] = value }
        return fields.entries.joinToString(",", "{", "}") { (key, value) -> "\"$key\": $value" }
    }

    private fun postBody(content: String): ResultActionsDsl =
        mockMvc.post("/test/body") {
            contentType = MediaType.APPLICATION_JSON
            this.content = content
        }

    private fun expectFieldError(
        content: String,
        field: String,
        message: String,
    ) {
        postBody(content).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("VALIDATION_ERROR") }
            jsonPath("$.error.message") { value("Validation failed") }
            jsonPath("$.error.details[0].field") { value(field) }
            jsonPath("$.error.details[0].message") { value(message) }
        }
    }

    @Test
    fun `a valid body still reaches the controller`() {
        postBody(bodyWith()).andExpect { status { isOk() } }
    }

    @Test
    fun `a missing field is named as required`() {
        expectFieldError(bodyWith("id" to null), "id", "This field is required.")
    }

    @Test
    fun `a null value for a required field is named as required`() {
        expectFieldError(bodyWith("name" to "null"), "name", "This field is required.")
    }

    @Test
    fun `a value of the wrong type is named as not valid`() {
        expectFieldError(bodyWith("count" to "\"ten\""), "count", "This value is not valid.")
    }

    @Test
    fun `a number too large for its field is named as not valid`() {
        expectFieldError(bodyWith("count" to "99999999999"), "count", "This value is not valid.")
    }

    @Test
    fun `an unknown enum value lists the allowed values`() {
        expectFieldError(bodyWith("kind" to "\"HALF\""), "kind", "Must be one of: EQUAL, EXACT.")
    }

    @Test
    fun `a malformed UUID is named`() {
        expectFieldError(bodyWith("id" to "\"not-a-uuid\""), "id", "Must be a valid UUID.")
    }

    @Test
    fun `a malformed date is named`() {
        expectFieldError(bodyWith("day" to "\"22/12/2026\""), "day", "Must be a date as YYYY-MM-DD.")
    }

    @Test
    fun `a field inside a list is named with its position`() {
        expectFieldError(
            bodyWith("items" to """[{"amount": 1}, {"amount": "x"}]"""),
            "items[1].amount",
            "This value is not valid.",
        )
    }

    @Test
    fun `malformed JSON and an empty body are refused without naming a field`() {
        listOf("""{"name": """, "").forEach {
            postBody(it).andExpect {
                status { isBadRequest() }
                jsonPath("$.error.code") { value("VALIDATION_ERROR") }
                jsonPath("$.error.message") { value("The request body is missing or is not valid JSON.") }
                jsonPath("$.error.details.length()") { value(0) }
            }
        }
    }

    @Test
    fun `no response shows parser internals`() {
        listOf(
            bodyWith("id" to null),
            bodyWith("count" to "\"ten\""),
            bodyWith("kind" to "\"HALF\""),
            """{"name": """,
            """{"name": "a",,}""",
        ).forEach {
            val response =
                postBody(it)
                    .andReturn()
                    .response.contentAsString
            listOf("tools.jackson", "Exception", "line:", "column:", "Body").forEach { internal ->
                assertFalse(response.contains(internal), "Response leaks '$internal': $response")
            }
        }
    }

    @Test
    fun `an unknown path returns 404`() {
        mockMvc.get("/test/nowhere").andExpect {
            status { isNotFound() }
            jsonPath("$.error.code") { value("NOT_FOUND") }
        }
    }

    @Test
    fun `an unknown path is logged without the path, which may hold an invite code`(output: CapturedOutput) {
        mockMvc.get("/test/pGnhPCIy6hjbpE6yZlHI6g/").andExpect { status { isNotFound() } }

        assertTrue(output.all.contains("Client error 404"))
        assertFalse(output.all.contains("pGnhPCIy6hjbpE6yZlHI6g"))
    }

    @Test
    fun `a wrong method returns 405 with the allowed methods`() {
        mockMvc.post("/test/json").andExpect {
            status { isMethodNotAllowed() }
            jsonPath("$.error.code") { value("METHOD_NOT_ALLOWED") }
            header { string("Allow", containsString("GET")) }
        }
    }

    @Test
    fun `a wrong content type returns 415`() {
        mockMvc
            .post("/test/body") {
                contentType = MediaType.TEXT_PLAIN
                content = "hello"
            }.andExpect {
                status { isUnsupportedMediaType() }
                jsonPath("$.error.code") { value("UNSUPPORTED_MEDIA_TYPE") }
            }
    }

    @Test
    fun `an Accept header the endpoint cannot serve returns 406`() {
        mockMvc
            .get("/test/json") { accept(MediaType.parseMediaType("text/csv")) }
            .andExpect { status { isNotAcceptable() } }
    }

    @Test
    fun `a missing query parameter is named`() {
        mockMvc.get("/test/param").andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("VALIDATION_ERROR") }
            jsonPath("$.error.details[0].field") { value("page") }
            jsonPath("$.error.details[0].message") { value("This field is required.") }
        }
    }

    @Test
    fun `a missing upload part is named`() {
        mockMvc
            .multipart("/test/upload") { file(MockMultipartFile("other", "a.png", "image/png", byteArrayOf(1))) }
            .andExpect {
                status { isBadRequest() }
                jsonPath("$.error.code") { value("VALIDATION_ERROR") }
                jsonPath("$.error.details[0].field") { value("file") }
            }
    }

    @Test
    fun `an upload over the size limit returns 413`() {
        mockMvc.post("/test/too-large").andExpect {
            status { isContentTooLarge() }
            jsonPath("$.error.code") { value("FILE_TOO_LARGE") }
        }
    }

    @Test
    fun `an upload that can't be read as multipart is a 400, logged as a client error`(output: CapturedOutput) {
        mockMvc.post("/test/unreadable-upload").andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("INVALID_UPLOAD") }
            jsonPath("$.error.message") { value("The upload could not be read. Send it as multipart/form-data.") }
        }
        assertFalse(output.out.contains("Unhandled exception"), "A client error was logged as unhandled")
        assertTrue(output.out.contains("Client error 400 (MultipartException)"), "It should be logged as a client error")
    }

    @Test
    fun `a bad path value keeps its existing response`() {
        mockMvc.get("/test/path/not-a-uuid").andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("BAD_REQUEST") }
            jsonPath("$.error.message") { value("Invalid value for parameter 'id'") }
        }
    }

    @Test
    fun `client errors are logged as warnings, not as unhandled exceptions`(output: CapturedOutput) {
        postBody(bodyWith("id" to null))
        postBody("""{"name": """)
        mockMvc.get("/test/nowhere")
        mockMvc.post("/test/json")

        assertFalse(output.out.contains("Unhandled exception"), "A client error was logged as unhandled")
        assertTrue(output.out.contains("WARN"), "Client errors should be logged as warnings")
        assertFalse(output.out.contains("\"Dinner\""), "The request body must not be logged")
    }
}
