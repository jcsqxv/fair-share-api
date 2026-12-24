package com.devspace.fairshareapi.shared.ratelimit

import com.github.benmanes.caffeine.cache.Cache
import com.github.benmanes.caffeine.cache.Caffeine
import io.github.bucket4j.Bandwidth
import io.github.bucket4j.Bucket
import org.springframework.stereotype.Component
import java.time.Duration

/** The kinds of limit, each with its own buckets. */
enum class RateLimit { IP, USER, JOIN }

/**
 * Token buckets kept in memory (FS-059), which is enough for one instance. Running several instances
 * needs a shared store instead (Bucket4j has Postgres and Redis back ends), or each gets its own limits.
 */
@Component
class RateLimiter(
    private val properties: RateLimitProperties,
) {
    private val buckets: Map<RateLimit, Cache<String, Bucket>> =
        RateLimit.entries.associateWith { limit ->
            Caffeine
                .newBuilder()
                .maximumSize(properties.maxTrackedKeys)
                // A bucket idle for its whole period is full again, so dropping it changes nothing
                .expireAfterAccess(period(limit))
                .build()
        }

    /** Takes one request from [key]'s bucket: null when allowed, otherwise the seconds until one is. */
    fun tryConsume(
        limit: RateLimit,
        key: String,
    ): Long? {
        if (!properties.enabled) return null
        val probe = buckets.getValue(limit).get(key) { newBucket(limit) }.tryConsumeAndReturnRemaining(1)
        if (probe.isConsumed) return null
        return maxOf(1, Duration.ofNanos(probe.nanosToWaitForRefill).toSeconds() + 1)
    }

    private fun newBucket(limit: RateLimit): Bucket {
        val capacity =
            when (limit) {
                RateLimit.IP -> properties.ipPerMinute
                RateLimit.USER -> properties.userPerMinute
                RateLimit.JOIN -> properties.joinPerHour
            }
        return Bucket
            .builder()
            .addLimit(
                Bandwidth
                    .builder()
                    .capacity(capacity)
                    .refillGreedy(capacity, period(limit))
                    .build(),
            ).build()
    }

    private fun period(limit: RateLimit): Duration = if (limit == RateLimit.JOIN) Duration.ofHours(1) else Duration.ofMinutes(1)
}
