package com.devspace.fairshareapi.users.service

import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import com.devspace.fairshareapi.users.domain.User
import com.jayway.jsonpath.JsonPath
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.test.context.TestPropertySource
import org.springframework.test.web.servlet.get
import java.sql.Connection
import java.sql.DriverManager
import java.time.Instant
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * The app sends several requests at once right after someone's first sign-in. Each test holds all of
 * them at their insert with a table lock, so every one has already found no user, then lets them go.
 */
@TestPropertySource(
    properties = [
        // One connection for each request waiting at the lock, and a spare for the test's own queries
        "spring.datasource.hikari.maximum-pool-size=12",
        "spring.datasource.hikari.minimum-idle=0",
    ],
)
class FirstSignInIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    private val executor = Executors.newFixedThreadPool(REQUESTS)

    private val unique = UUID.randomUUID().toString()
    private val email = "new-$unique@example.com"

    @AfterEach
    fun tearDown() {
        executor.shutdownNow()
    }

    @Test
    fun `ten first requests at once all succeed and create one user with one identity`() {
        val token = tokenFor("sub-$unique")

        val responses = sendTogether("users", List(REQUESTS) { token })

        assertThat(responses.map { it.status }).containsOnly(200)
        assertThat(userIds()).hasSize(1)
        assertThat(responses.map { it.userId() }).containsOnly(userIds().single())
        assertThat(subjectsOf(userIds().single())).containsExactly("sub-$unique")
    }

    @Test
    fun `ten first requests at once link a new identity to an existing email once`() {
        val existing = userRepository.save(User(email = email, displayName = "New Person"))
        val token = tokenFor("sub-$unique")

        val responses = sendTogether("external_identities", List(REQUESTS) { token })

        assertThat(responses.map { it.status }).containsOnly(200)
        assertThat(responses.map { it.userId() }).containsOnly(existing.id.toString())
        assertThat(userIds()).containsExactly(existing.id.toString())
        assertThat(subjectsOf(existing.id.toString())).containsExactly("sub-$unique")
    }

    @Test
    fun `two logins of one new person at once end up on the same user`() {
        val tokens = listOf(tokenFor("first-$unique"), tokenFor("second-$unique"))

        val responses = sendTogether("users", List(REQUESTS) { tokens[it % 2] })

        assertThat(responses.map { it.status }).containsOnly(200)
        assertThat(userIds()).hasSize(1)
        assertThat(responses.map { it.userId() }).containsOnly(userIds().single())
        assertThat(subjectsOf(userIds().single())).containsExactlyInAnyOrder("first-$unique", "second-$unique")
    }

    /** Sends one request per token, and releases them once all are waiting to insert into [table]. */
    private fun sendTogether(
        table: String,
        tokens: List<String>,
    ): List<MockHttpServletResponse> {
        val lock =
            DriverManager.getConnection(postgresContainer.jdbcUrl, postgresContainer.username, postgresContainer.password)
        return lock.use {
            lock.autoCommit = false
            // Lets reads through and holds back every insert
            lock.createStatement().use { it.execute("LOCK TABLE $table IN SHARE MODE") }
            val requests =
                tokens.map { token ->
                    executor.submit<MockHttpServletResponse> {
                        mockMvc
                            .get("/api/v1/account") { header("Authorization", "Bearer $token") }
                            .andReturn()
                            .response
                    }
                }
            awaitWaiting(lock, table, tokens.size)
            lock.rollback()
            requests.map { it.get(30, TimeUnit.SECONDS) }
        }
    }

    private fun awaitWaiting(
        connection: Connection,
        table: String,
        expected: Int,
    ) {
        val deadline = Instant.now().plusSeconds(20)
        var waiting = 0
        while (Instant.now().isBefore(deadline)) {
            waiting =
                connection.createStatement().use { statement ->
                    statement
                        .executeQuery("SELECT count(*) FROM pg_locks WHERE relation = '$table'::regclass AND NOT granted")
                        .use {
                            it.next()
                            it.getInt(1)
                        }
                }
            if (waiting == expected) return
            Thread.sleep(20)
        }
        throw AssertionError("Only $waiting of $expected requests reached their insert into $table")
    }

    private fun tokenFor(subject: String): String {
        val token = "token-$subject"
        val jwt =
            Jwt
                .withTokenValue(token)
                .header("alg", "RS256")
                .subject(subject)
                .issuer("http://localhost/realms/test")
                .claim("email", email)
                .claim("email_verified", true)
                .claim("name", "New Person")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .build()
        whenever(jwtDecoder.decode(token)).thenReturn(jwt)
        return token
    }

    private fun MockHttpServletResponse.userId(): String = JsonPath.read(contentAsString, "$.id")

    private fun userIds(): List<String> =
        jdbcTemplate.queryForList("SELECT id::text FROM users WHERE email = ?", String::class.java, email).filterNotNull()

    private fun subjectsOf(userId: String): List<String> =
        jdbcTemplate
            .queryForList("SELECT external_subject FROM external_identities WHERE user_id = ?::uuid", String::class.java, userId)
            .filterNotNull()

    private companion object {
        const val REQUESTS = 10
    }
}
