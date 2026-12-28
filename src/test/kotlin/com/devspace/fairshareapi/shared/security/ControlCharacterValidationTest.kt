package com.devspace.fairshareapi.shared.security

import com.devspace.fairshareapi.currencies.service.ExchangeRateService
import com.devspace.fairshareapi.groups.domain.Group
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.whenever
import org.springframework.http.MediaType
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.patch
import org.springframework.test.web.servlet.post
import tools.jackson.databind.json.JsonMapper
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * What people type is shown to others in the app and in emails. One-line values take no control
 * characters at all, line breaks included; text meant to span lines takes line breaks and tabs only.
 */
class ControlCharacterValidationTest : ApiSecurityTestBase() {
    // Currency lookup calls an external provider; it is not under test here.
    @MockitoBean
    lateinit var exchangeRateService: ExchangeRateService

    private lateinit var ama: TestUser
    private lateinit var kofi: TestUser
    private lateinit var group: Group
    private val json = JsonMapper.builder().build()

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        kofi = createUser("Kofi")
        group = createGroup(ama, kofi)
    }

    private fun send(
        method: String,
        path: String,
        body: Map<String, Any?>,
        caller: TestUser = ama,
    ): ResultActionsDsl {
        val content = json.writeValueAsString(body)
        val build: org.springframework.test.web.servlet.MockHttpServletRequestDsl.() -> Unit = {
            header("Authorization", caller.bearer)
            contentType = MediaType.APPLICATION_JSON
            this.content = content
        }
        return if (method == "PATCH") mockMvc.patch(path, dsl = build) else mockMvc.post(path, dsl = build)
    }

    private fun expense(
        title: String = "Dinner",
        category: String? = null,
        notes: String? = null,
    ) = mapOf(
        "title" to title,
        "amount" to 1000,
        "category" to category,
        "notes" to notes,
        "payers" to listOf(mapOf("userId" to ama.id)),
        "expenseDate" to LocalDate.now().toString(),
        "splitType" to "EQUAL",
        "splits" to listOf(mapOf("userId" to ama.id), mapOf("userId" to kofi.id)),
    )

    private fun ResultActionsDsl.refuses(field: String) =
        andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("VALIDATION_ERROR") }
            jsonPath("$.error.details[0].field") { value(field) }
        }

    private val expenses get() = "/api/v1/groups/${group.id}/expenses"

    @Test
    fun `one-line values refuse line breaks and other control characters`() {
        listOf("Rent\nBcc: x@example.com", "Rent\r", "Rent\tdue", "Rent\u0000", "Rent\u001b[31m", "Rent\u0085", "Rent\u2028due").forEach {
            send("POST", expenses, expense(title = it)).refuses("title")
        }
        send("POST", expenses, expense(category = "Food\n")).refuses("category")
        send(
            "POST",
            "/api/v1/groups/${group.id}/recurring-expenses",
            expense(title = "Rent\nX") - "expenseDate" + mapOf("frequency" to "WEEKLY", "startDate" to LocalDate.now().toString()),
        ).refuses("title")
        send("POST", "/api/v1/groups", mapOf("name" to "Flat\n4", "currency" to "USD")).refuses("name")
        send("PATCH", "/api/v1/groups/${group.id}", mapOf("name" to "Flat\t4")).refuses("name")
        send("PATCH", "/api/v1/account", mapOf("displayName" to "Ama\nMensah")).refuses("displayName")
        send(
            "POST",
            "/api/v1/groups/${group.id}/settlements",
            mapOf("recipientId" to ama.id, "amount" to 500, "proofReference" to "MOMO\n123"),
            caller = kofi,
        ).refuses("proofReference")
    }

    @Test
    fun `text meant to span lines keeps its line breaks but refuses other control characters`() {
        send("POST", expenses, expense(notes = "Line one\nLine two\r\n\tindented")).andExpect {
            status { isCreated() }
            jsonPath("$.notes") { value("Line one\nLine two\r\n\tindented") }
        }
        send("POST", expenses, expense(notes = "Bell\u0007")).refuses("notes")
        send("POST", "/api/v1/groups", mapOf("name" to "Flat 4", "currency" to "USD", "description" to "Top\nfloor")).andExpect {
            status { isCreated() }
        }
        send("POST", "/api/v1/groups", mapOf("name" to "Flat 4", "currency" to "USD", "description" to "Top\u0000")).refuses("description")
        send(
            "POST",
            "/api/v1/groups/${group.id}/settlements",
            mapOf("recipientId" to ama.id, "amount" to 500, "proofReference" to "MOMO-1", "note" to "Sent\u001b"),
            caller = kofi,
        ).refuses("note")
        send(
            "POST",
            "/api/v1/groups/${group.id}/settlements/${UUID.randomUUID()}/dispute",
            mapOf("reason" to "Never arrived\u0000"),
        ).refuses("reason")
    }

    @Test
    fun `plain text, accents and emoji are still accepted`() {
        send("POST", expenses, expense(title = "Café – Kɔfi's 🎉 dinner", category = "Food & drink")).andExpect {
            status { isCreated() }
            jsonPath("$.title") { value("Café – Kɔfi's 🎉 dinner") }
        }
    }

    @Test
    fun `a name from the sign-in token has its control characters turned into spaces`() {
        val token = "token-${UUID.randomUUID()}"
        val email = "esi-${UUID.randomUUID()}@example.com"
        whenever(jwtDecoder.decode(token)).thenReturn(
            Jwt
                .withTokenValue(token)
                .header("alg", "RS256")
                .subject("sub-${UUID.randomUUID()}")
                .issuer("http://localhost/realms/test")
                .claim("email", email)
                .claim("email_verified", true)
                .claim("name", "Esi\nBcc: x@example.com\u0000")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .build(),
        )
        val body =
            mockMvc
                .get("/api/v1/account") { header("Authorization", "Bearer $token") }
                .andExpect { status { isOk() } }
                .andReturn()
                .response.contentAsString
        assertThat(json.readTree(body)["displayName"].asString()).isEqualTo("Esi Bcc: x@example.com")
    }
}
