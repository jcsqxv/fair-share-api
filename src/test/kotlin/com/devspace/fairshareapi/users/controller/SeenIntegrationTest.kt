package com.devspace.fairshareapi.users.controller

import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import com.jayway.jsonpath.JsonPath
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.patch
import org.springframework.test.web.servlet.put
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Which tour and hints a person has been shown, kept with their account. */
class SeenIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Test
    fun `a new account has seen nothing, and what is marked is listed in a fixed order`() {
        val ama = createUser("Ama")
        assertSeen(ama)

        listOf("tour", "b2", "b-hint", "1st").forEach { mark(ama, it).andExpect { status { isNoContent() } } }

        assertSeen(ama, "1st", "b-hint", "b2", "tour")
        // Sent with the account wherever the account itself is
        mockMvc
            .patch("/api/v1/account") {
                header("Authorization", ama.bearer)
                contentType = MediaType.APPLICATION_JSON
                content = """{"displayName": "Ama B"}"""
            }.andExpect { jsonPath("$.seen.length()") { value(4) } }
    }

    @Test
    fun `marking a name again changes nothing`() {
        val ama = createUser("Ama")

        repeat(2) { mark(ama, "tour").andExpect { status { isNoContent() } } }

        assertSeen(ama, "tour")
    }

    @Test
    fun `each person has their own list, and nobody else is sent it`() {
        val ama = createUser("Ama")
        val kofi = createUser("Kofi")
        val group = createGroup(ama, kofi)

        mark(ama, "tour")

        assertSeen(kofi)
        mockMvc.get("/api/v1/groups/${group.id}") { header("Authorization", kofi.bearer) }.andExpect {
            status { isOk() }
            jsonPath("$..seen") { isEmpty() }
        }
        mockMvc.put("/api/v1/account/seen/tour").andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `a name that isn't allowed is refused`() {
        val ama = createUser("Ama")

        listOf("Tour", "a_b", "a.b", "a b", "é", "a".repeat(41)).forEach {
            mark(ama, it).andExpect {
                status { isBadRequest() }
                jsonPath("$.error.code") { value("INVALID_SEEN_NAME") }
            }
        }
        mark(ama, "a".repeat(40)).andExpect { status { isNoContent() } }

        assertSeen(ama, "a".repeat(40))
    }

    @Test
    fun `the 51st name is refused, while one already there is still accepted`() {
        val ama = createUser("Ama")
        fill(ama, 50)

        mark(ama, "one-more").andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("SEEN_LIMIT_REACHED") }
        }
        mark(ama, "hint-1").andExpect { status { isNoContent() } }

        assertThat(count(ama)).isEqualTo(50)
    }

    @Test
    fun `names marked at the same moment are all kept`() {
        val ama = createUser("Ama")
        val names = (1..8).map { "hint-$it" }

        val statuses = markAtOnce(ama, names + names)

        assertThat(statuses).containsOnly(204)
        assertThat(count(ama)).isEqualTo(8)
    }

    @Test
    fun `the limit holds for names marked at the same moment`() {
        val ama = createUser("Ama")
        fill(ama, 48)

        val statuses = markAtOnce(ama, (1..8).map { "late-$it" })

        assertThat(statuses.sorted()).containsExactly(204, 204, 400, 400, 400, 400, 400, 400)
        assertThat(count(ama)).isEqualTo(50)
    }

    private fun mark(
        user: TestUser,
        name: String,
    ): ResultActionsDsl = mockMvc.put("/api/v1/account/seen/{name}", name) { header("Authorization", user.bearer) }

    private fun markAtOnce(
        user: TestUser,
        names: List<String>,
    ): List<Int> {
        val pool = Executors.newFixedThreadPool(names.size)
        try {
            val start = CountDownLatch(1)
            val results =
                names.map { name ->
                    pool.submit<Int> {
                        start.await()
                        mark(user, name).andReturn().response.status
                    }
                }
            start.countDown()
            return results.map { it.get(30, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
    }

    private fun fill(
        user: TestUser,
        howMany: Int,
    ) = (1..howMany).forEach {
        jdbcTemplate.update("INSERT INTO user_seen (user_id, name) VALUES (?, ?)", user.id, "hint-$it")
    }

    private fun count(user: TestUser): Int =
        jdbcTemplate.queryForObject("SELECT count(*) FROM user_seen WHERE user_id = ?", Int::class.java, user.id)!!

    private fun assertSeen(
        user: TestUser,
        vararg names: String,
    ) {
        val body =
            mockMvc
                .get("/api/v1/account") { header("Authorization", user.bearer) }
                .andExpect { status { isOk() } }
                .andReturn()
                .response.contentAsString
        assertThat(JsonPath.read<List<String>>(body, "$.seen")).containsExactly(*names)
    }
}
