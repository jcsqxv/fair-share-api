package com.devspace.fairshareapi.shared.ratelimit

import com.github.benmanes.caffeine.cache.Cache
import com.github.benmanes.caffeine.cache.Caffeine
import io.github.bucket4j.Bandwidth
import io.github.bucket4j.Bucket
import io.github.bucket4j.BucketConfiguration
import io.github.bucket4j.distributed.ExpirationAfterWriteStrategy
import io.github.bucket4j.distributed.jdbc.PrimaryKeyMapper
import io.github.bucket4j.postgresql.Bucket4jPostgreSQL
import io.github.bucket4j.postgresql.PostgreSQLSelectForUpdateBasedProxyManager
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.time.Duration
import javax.sql.DataSource

/** The kinds of limit, each with its own buckets. */
enum class RateLimit { IP, USER, JOIN }

/**
 * Token buckets, kept in memory for one instance or, with `app.rate-limit.store=postgres`, in the
 * database so that every instance shares one count. A Postgres bucket is a row locked while a request
 * takes from it; a row whose bucket has filled up again is removed by [RateLimitCleanupJob].
 */
@Component
class RateLimiter(
    private val properties: RateLimitProperties,
    dataSource: DataSource,
) {
    private val logger = LoggerFactory.getLogger(this::class.java)

    private val configurations: Map<RateLimit, BucketConfiguration> =
        RateLimit.entries.associateWith { limit ->
            BucketConfiguration
                .builder()
                .addLimit(
                    Bandwidth
                        .builder()
                        .capacity(capacity(limit))
                        .refillGreedy(capacity(limit), period(limit))
                        .build(),
                ).build()
        }

    private val memory: Map<RateLimit, Cache<String, Bucket>> =
        RateLimit.entries.associateWith { limit ->
            Caffeine
                .newBuilder()
                .maximumSize(properties.maxTrackedKeys)
                // A bucket idle for its whole period is full again, so dropping it changes nothing
                .expireAfterAccess(period(limit))
                .build()
        }

    private val shared: PostgreSQLSelectForUpdateBasedProxyManager<String>? =
        if (properties.store == RateLimitStore.POSTGRES) {
            Bucket4jPostgreSQL
                .selectForUpdateBasedBuilder(dataSource)
                .primaryKeyMapper(PrimaryKeyMapper.STRING)
                .table("rate_limit_buckets")
                // A row may go once its bucket is full again: a new one would be the same
                .expirationAfterWrite(ExpirationAfterWriteStrategy.basedOnTimeForRefillingBucketUpToMax(Duration.ofSeconds(10)))
                .build()
        } else {
            null
        }

    /** Takes one request from [key]'s bucket: null when allowed, otherwise the seconds until one is. */
    fun tryConsume(
        limit: RateLimit,
        key: String,
    ): Long? {
        if (!properties.enabled) return null
        val probe =
            try {
                bucket(limit, key).tryConsumeAndReturnRemaining(1)
            } catch (ex: Exception) {
                // The store can't be reached: let the request through rather than refuse everyone
                logger.warn("Rate limit store failed, request allowed: {}", ex.message)
                return null
            }
        if (probe.isConsumed) return null
        return maxOf(1, Duration.ofNanos(probe.nanosToWaitForRefill).toSeconds() + 1)
    }

    /** Removes shared buckets that are full again, in batches; 0 with the memory store. */
    fun removeExpired(): Int {
        val store = shared ?: return 0
        var removed = 0
        do {
            val batch = store.removeExpired(CLEANUP_BATCH)
            removed += batch
        } while (batch == CLEANUP_BATCH)
        return removed
    }

    private fun bucket(
        limit: RateLimit,
        key: String,
    ): Bucket {
        val configuration = configurations.getValue(limit)
        return shared?.builder()?.build("${limit.name}:${key.take(MAX_KEY_LENGTH)}") { configuration }
            ?: memory.getValue(limit).get(key) { Bucket.builder().addLimit(configuration.bandwidths.single()).build() }
    }

    private fun capacity(limit: RateLimit): Long =
        when (limit) {
            RateLimit.IP -> properties.ipPerMinute
            RateLimit.USER -> properties.userPerMinute
            RateLimit.JOIN -> properties.joinPerHour
        }

    private fun period(limit: RateLimit): Duration = if (limit == RateLimit.JOIN) Duration.ofHours(1) else Duration.ofMinutes(1)

    private companion object {
        const val CLEANUP_BATCH = 1000

        // The column holds 255; the kind's name and a colon come first
        const val MAX_KEY_LENGTH = 200
    }
}
