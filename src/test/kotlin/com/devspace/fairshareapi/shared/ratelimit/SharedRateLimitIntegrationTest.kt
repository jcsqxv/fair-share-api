package com.devspace.fairshareapi.shared.ratelimit

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.TestPropertySource
import java.util.UUID
import javax.sql.DataSource

/**
 * The same limits with their counts kept in Postgres, as when several instances run: every test of
 * [RateLimitIntegrationTest] again, and counts shared between two limiters on one database.
 */
@TestPropertySource(properties = ["app.rate-limit.store=postgres"])
class SharedRateLimitIntegrationTest : RateLimitIntegrationTest() {
    @Autowired
    private lateinit var rateLimiter: RateLimiter

    @Autowired
    private lateinit var properties: RateLimitProperties

    @Autowired
    private lateinit var dataSource: DataSource

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var cleanupJob: RateLimitCleanupJob

    @Test
    fun `two instances on one database share one count`() {
        // A second limiter on the same database stands in for another instance
        val otherInstance = RateLimiter(properties, dataSource)
        val key = UUID.randomUUID().toString()

        repeat(6) { assertThat(rateLimiter.tryConsume(RateLimit.JOIN, key)).isNull() }
        repeat(4) { assertThat(otherInstance.tryConsume(RateLimit.JOIN, key)).isNull() }

        assertThat(otherInstance.tryConsume(RateLimit.JOIN, key)).isNotNull().isPositive()
        assertThat(rateLimiter.tryConsume(RateLimit.JOIN, key)).isNotNull().isPositive()
    }

    @Test
    fun `the clean-up drops buckets that are full again and keeps the rest`() {
        val refilled = UUID.randomUUID().toString()
        val inUse = UUID.randomUUID().toString()
        rateLimiter.tryConsume(RateLimit.JOIN, refilled)
        rateLimiter.tryConsume(RateLimit.JOIN, inUse)
        jdbcTemplate.update(
            "UPDATE rate_limit_buckets SET expires_at = ? WHERE id = ?",
            System.currentTimeMillis() - 1000,
            "JOIN:$refilled",
        )

        cleanupJob.removeExpiredBuckets()

        assertThat(rows("JOIN:$refilled")).isZero()
        assertThat(rows("JOIN:$inUse")).isOne()
    }

    private fun rows(id: String): Int =
        jdbcTemplate.queryForObject("SELECT count(*) FROM rate_limit_buckets WHERE id = ?", Int::class.java, id)!!
}
