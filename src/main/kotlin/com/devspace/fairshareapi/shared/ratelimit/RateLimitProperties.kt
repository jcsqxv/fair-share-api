package com.devspace.fairshareapi.shared.ratelimit

import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Configuration

@Configuration
@EnableConfigurationProperties(RateLimitProperties::class)
class RateLimitConfig

/** Request limits, set under `app.rate-limit`. */
@ConfigurationProperties("app.rate-limit")
data class RateLimitProperties(
    val enabled: Boolean = true,
    /** Requests a minute from one address, before the token is checked: limits forged-token floods too. */
    val ipPerMinute: Long = 300,
    /** Requests a minute from one logged-in person, across the API. */
    val userPerMinute: Long = 120,
    /** Attempts an hour to join a group by invite code, right or wrong: the code is the only secret. */
    val joinPerHour: Long = 10,
    /** Buckets kept per kind in memory; the idle ones are dropped first. */
    val maxTrackedKeys: Long = 100_000,
    /** Where the counts are kept: MEMORY for one instance, POSTGRES to share them between several. */
    val store: RateLimitStore = RateLimitStore.MEMORY,
)

enum class RateLimitStore { MEMORY, POSTGRES }
