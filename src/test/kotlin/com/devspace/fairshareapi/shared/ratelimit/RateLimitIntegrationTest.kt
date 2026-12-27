package com.devspace.fairshareapi.shared.ratelimit

import com.devspace.fairshareapi.groups.domain.GroupInvite
import com.devspace.fairshareapi.groups.domain.InviteCodeDuration
import com.devspace.fairshareapi.groups.repository.GroupInviteRepository
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.security.oauth2.jwt.BadJwtException
import org.springframework.test.context.TestPropertySource
import org.springframework.test.web.servlet.MockHttpServletRequestDsl
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import java.time.Instant
import java.util.UUID
import kotlin.random.Random

/**
 * Rate limits with small limits, so they are reached quickly. Every test sends from its own
 * address, so the per-IP buckets of one test don't touch another's.
 */
@TestPropertySource(
    properties = [
        "app.rate-limit.ip-per-minute=20",
        "app.rate-limit.user-per-minute=15",
        "app.rate-limit.join-per-hour=10",
    ],
)
open class RateLimitIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var groupInviteRepository: GroupInviteRepository

    private val ip = "10.${Random.nextInt(256)}.${Random.nextInt(256)}.${Random.nextInt(1, 255)}"

    @Test
    fun `guessing invite codes stops at the join limit, with a 429 and Retry-After`() {
        val kofi = createUser("Kofi")

        repeat(10) { join(kofi, "WRONG$it").andExpect { status { isNotFound() } } }

        join(kofi, "WRONG10").andExpect {
            status { isTooManyRequests() }
            header { exists("Retry-After") }
            jsonPath("$.error.code") { value("RATE_LIMITED") }
            jsonPath("$.error.message") { exists() }
            jsonPath("$.error.details.length()") { value(0) }
        }
        val retryAfter =
            join(kofi, "WRONG11")
                .andReturn()
                .response
                .getHeader("Retry-After")!!
                .toLong()
        // One attempt comes back every six minutes
        assertThat(retryAfter).isBetween(1L, 360L)

        // The join limit doesn't block the rest of the API
        mockMvc.get("/api/v1/groups") { auth(kofi) }.andExpect { status { isOk() } }
    }

    @Test
    fun `looking at an invite doesn't count as an attempt to join`() {
        val kofi = createUser("Kofi")
        val ama = createUser("Ama")
        val code = UUID.randomUUID().toString().take(22)
        groupInviteRepository.save(
            GroupInvite(
                group = createGroup(ama),
                duration = InviteCodeDuration.ONE_DAY,
                code = code,
                expiresAt = Instant.now().plusSeconds(3600),
                active = true,
                createdBy = ama.user,
            ),
        )

        repeat(11) { mockMvc.get("/api/v1/invites/$code") { auth(kofi) }.andExpect { status { isOk() } } }

        join(kofi, code).andExpect { status { isOk() } }
    }

    @Test
    fun `one person's limit doesn't affect another's`() {
        val kofi = createUser("Kofi")
        val yaw = createUser("Yaw")
        repeat(11) { join(kofi, "WRONG$it") }

        join(yaw, "WRONG").andExpect { status { isNotFound() } }
    }

    @Test
    fun `each person has a general limit across the API`() {
        val kofi = createUser("Kofi")
        val yaw = createUser("Yaw")

        repeat(15) { mockMvc.get("/api/v1/groups") { auth(kofi) }.andExpect { status { isOk() } } }

        mockMvc.get("/api/v1/account") { auth(kofi) }.andExpect {
            status { isTooManyRequests() }
            jsonPath("$.error.code") { value("RATE_LIMITED") }
        }
        mockMvc.get("/api/v1/groups") { auth(yaw) }.andExpect { status { isOk() } }
    }

    @Test
    fun `an address has a limit, also for requests without a valid token`() {
        // As the real decoder does with a forged token
        val forged = "forged-${UUID.randomUUID()}"
        whenever(jwtDecoder.decode(forged)).thenThrow(BadJwtException("bad signature"))
        repeat(20) {
            mockMvc
                .get("/api/v1/groups") {
                    from(ip)
                    header("Authorization", "Bearer $forged")
                }.andExpect { status { isUnauthorized() } }
        }

        mockMvc.post("/api/v1/email/unsubscribe?token=bad") { from(ip) }.andExpect {
            status { isTooManyRequests() }
            header { exists("Retry-After") }
            jsonPath("$.error.code") { value("RATE_LIMITED") }
        }
        mockMvc
            .post(
                "/api/v1/email/unsubscribe?token=bad",
            ) { from("192.0.2.${Random.nextInt(1, 255)}") }
            .andExpect { status { isBadRequest() } }
    }

    private fun join(
        user: TestUser,
        code: String,
    ): ResultActionsDsl =
        mockMvc.post("/api/v1/groups/join") {
            auth(user)
            contentType = MediaType.APPLICATION_JSON
            content = """{"code": "$code"}"""
        }

    // Each person sends from an address of their own, so the per-IP limit isn't what's reached
    private fun MockHttpServletRequestDsl.auth(user: TestUser) {
        header("Authorization", user.bearer)
        from("172.16.${user.id.hashCode() and 0xff}.${(user.id.hashCode() shr 8 and 0xfe) + 1}")
    }

    private fun MockHttpServletRequestDsl.from(address: String) {
        with { it.apply { remoteAddr = address } }
    }
}
