package com.devspace.fairshareapi.shared.openapi

import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.test.context.TestPropertySource
import org.springframework.test.web.servlet.get
import tools.jackson.databind.JsonNode
import tools.jackson.databind.SerializationFeature
import tools.jackson.databind.cfg.JsonNodeFeature
import tools.jackson.databind.json.JsonMapper
import java.nio.file.Files
import java.nio.file.Path

/**
 * The API description, as the dev profile serves it, and the committed contract in
 * docs/api/openapi.json, which must match the real endpoints. After changing the API, update it with
 * `UPDATE_OPENAPI=true ./gradlew test --tests '*ApiDocsIntegrationTest'` and commit the file.
 */
@TestPropertySource(properties = ["springdoc.api-docs.enabled=true", "springdoc.swagger-ui.enabled=true"])
class ApiDocsIntegrationTest : ApiSecurityTestBase() {
    /** Writes keys sorted at every level, which springdoc alone does not do for schemas, so the file is stable. */
    private val mapper =
        JsonMapper
            .builder()
            .enable(SerializationFeature.INDENT_OUTPUT)
            .enable(JsonNodeFeature.WRITE_PROPERTIES_SORTED)
            .build()

    @Test
    fun `the description and Swagger UI are served without a login`() {
        mockMvc.get("/swagger-ui/index.html").andExpect { status { isOk() } }

        val doc = apiDocs()
        assertThat(doc.at("/components/securitySchemes/bearerAuth/scheme").asString()).isEqualTo("bearer")
        assertThat(doc.at("/components/securitySchemes/bearerAuth/bearerFormat").asString()).isEqualTo("JWT")
        assertThat(doc.at("/security/0").has("bearerAuth")).isTrue()
    }

    @Test
    fun `public endpoints need no token`() {
        assertThat(apiDocs().at("/paths/~1api~1v1~1email~1unsubscribe/post/security").isEmpty).isTrue()
    }

    @Test
    fun `errors share one body, and the common statuses are described`() {
        val doc = apiDocs()
        assertThat(doc.at("/components/schemas/ErrorResponse/properties/error/\$ref").asString())
            .isEqualTo("#/components/schemas/ErrorBody")
        val responses = doc.at("/paths/~1api~1v1~1groups/get/responses")
        listOf("400", "401", "429").forEach {
            assertThat(responses.at("/$it/content/application~1json/schema/\$ref").asString())
                .`as`(it)
                .isEqualTo("#/components/schemas/ErrorResponse")
        }
        assertThat(responses.at("/429/description").asString()).contains("RATE_LIMITED", "Retry-After")
    }

    @Test
    fun `paging is shown as page, size and sort parameters`() {
        val node = apiDocs().at("/paths/~1api~1v1~1groups/get/parameters")
        val params = (0 until node.size()).map { node.get(it).get("name").asString() }

        assertThat(params).contains("page", "size", "sort").doesNotContain("pageable")
    }

    @Test
    fun `money fields say they are in minor units`() {
        val amount = apiDocs().at("/components/schemas/ExpenseRequest/properties/amount")

        assertThat(amount.get("description").asString()).contains("minor units")
        assertThat(amount.get("format").asString()).isEqualTo("int64")
    }

    @Test
    fun `creating something is documented as 201 with the new resource`() {
        val doc = apiDocs()
        mapOf(
            "/api/v1/groups" to "GroupDetailDTO",
            "/api/v1/groups/{groupId}/expenses" to "ExpenseDetailDTO",
            "/api/v1/groups/{groupId}/recurring-expenses" to "RecurringExpenseDTO",
            "/api/v1/groups/{groupId}/settlements" to "SettlementDTO",
        ).forEach { (path, schema) ->
            val responses = doc.at("/paths/${pointer(path)}/post/responses")
            assertThat(responses.has("200")).`as`("$path has no 200").isFalse()
            assertThat(successSchema(responses.get("201"))).`as`(path).isEqualTo("#/components/schemas/$schema")
        }
    }

    @Test
    fun `joining documents both outcomes`() {
        val responses = apiDocs().at("/paths/${pointer("/api/v1/groups/join")}/post/responses")

        assertThat(successSchema(responses.get("200"))).isEqualTo("#/components/schemas/GroupDetailDTO")
        assertThat(successSchema(responses.get("202"))).isEqualTo("#/components/schemas/JoinRequestDTO")
    }

    @Test
    fun `responses are described as JSON`() {
        val operations = apiDocs().get("paths").values().flatMap { it.values() }
        val mediaTypes =
            operations.flatMap { operation ->
                operation.get("responses").properties().flatMap { (status, response) ->
                    response.get("content")?.propertyNames()?.map { status to it } ?: emptyList()
                }
            }

        assertThat(mediaTypes.map { it.second }).doesNotContain("*/*")
        assertThat(mediaTypes.filter { it.first.startsWith("2") }.map { it.second }.distinct())
            .containsExactly("application/json")
    }

    @Test
    fun `the committed contract matches the endpoints, with its keys sorted`() {
        val actual = apiDocs()
        val expected = mapper.writeValueAsString(actual) + "\n"
        val file = Path.of("docs/api/openapi.json")
        if (System.getenv("UPDATE_OPENAPI") == "true") {
            Files.createDirectories(file.parent)
            Files.writeString(file, expected)
        }
        val update = "run UPDATE_OPENAPI=true ./gradlew test --tests '*ApiDocsIntegrationTest' and commit it"
        assertThat(Files.exists(file)).`as`("docs/api/openapi.json is missing; see this class's KDoc").isTrue()
        val committed = Files.readString(file)
        assertThat(mapper.readTree(committed)).`as`("docs/api/openapi.json is out of date: $update").isEqualTo(actual)
        // Same content, so only the key order or layout can differ; sorted keys keep regenerated diffs small
        assertThat(committed).`as`("docs/api/openapi.json is not sorted: $update").isEqualTo(expected)
    }

    /** The JSON schema of a response; empty when the status, or its JSON body, is missing. */
    private fun successSchema(response: JsonNode?): String? = response?.at("/content/application~1json/schema/\$ref")?.asString()

    private fun pointer(path: String) = path.replace("~", "~0").replace("/", "~1")

    private fun apiDocs(): JsonNode =
        mapper.readTree(
            mockMvc
                .get("/v3/api-docs")
                .andExpect { status { isOk() } }
                .andReturn()
                .response.contentAsString,
        )
}
