package com.devspace.fairshareapi.shared.config

import com.devspace.fairshareapi.currencies.dto.Currency
import com.github.benmanes.caffeine.cache.Caffeine
import com.github.benmanes.caffeine.cache.Expiry
import jakarta.servlet.http.HttpServletRequest
import net.javacrumbs.shedlock.provider.jdbctemplate.JdbcTemplateLockProvider
import net.javacrumbs.shedlock.spring.annotation.EnableSchedulerLock
import org.springframework.beans.factory.annotation.Value
import org.springframework.cache.CacheManager
import org.springframework.cache.annotation.EnableCaching
import org.springframework.cache.caffeine.CaffeineCacheManager
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Scope
import org.springframework.context.annotation.ScopedProxyMode
import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.web.client.RestClient
import org.springframework.web.context.WebApplicationContext
import java.net.http.HttpClient
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneOffset
import java.util.TimeZone

@Configuration
@EnableCaching
@EnableScheduling
@EnableSchedulerLock(defaultLockAtMostFor = "10m")
class AppConfig(
    @param:Value($$"${app.exchange-rates.cache-ttl-minutes}")
    private val exchangeRateCacheTTLMins: Long,
    private val jdbcTemplate: JdbcTemplate,
) {
    @Bean
    @Scope(value = WebApplicationContext.SCOPE_REQUEST, proxyMode = ScopedProxyMode.TARGET_CLASS)
    fun requestContext(request: HttpServletRequest): RequestContext = RequestContext(ipAddress = request.remoteAddr)

    @Bean
    fun restClient(): RestClient {
        val httpClient =
            HttpClient
                .newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build()

        val requestFactory =
            JdkClientHttpRequestFactory(httpClient)
                .apply {
                    setReadTimeout(Duration.ofSeconds(5))
                }

        return RestClient
            .builder()
            .requestFactory(requestFactory)
            .build()
    }

    @Bean
    fun cacheManager(): CacheManager {
        val caffeineCacheManager = CaffeineCacheManager()
        caffeineCacheManager.registerCustomCache(
            "exchangeRates",
            Caffeine
                .newBuilder()
                .expireAfterWrite(Duration.ofMinutes(exchangeRateCacheTTLMins))
                .build(),
        )
        caffeineCacheManager.registerCustomCache(
            "supportedCurrencies",
            Caffeine
                .newBuilder()
                .expireAfter(
                    object : Expiry<Any, Any> {
                        override fun expireAfterCreate(
                            key: Any,
                            value: Any,
                            currentTime: Long,
                        ): Long {
                            if (value is List<*>) {
                                val firstCurrency = value.firstOrNull() as? Currency
                                if (firstCurrency != null) {
                                    val expiration =
                                        firstCurrency.endDate
                                            .atTime(LocalTime.MAX)
                                            .toInstant(ZoneOffset.UTC)

                                    val duration = Duration.between(Instant.now(), expiration)
                                    return if (duration.isNegative) Duration.ofHours(1).toNanos() else duration.toNanos()
                                }
                            }
                            return Duration.ofHours(24).toNanos()
                        }

                        override fun expireAfterUpdate(
                            key: Any,
                            value: Any,
                            currentTime: Long,
                            currentDuration: Long,
                        ) = expireAfterCreate(key, value, currentTime)

                        override fun expireAfterRead(
                            key: Any,
                            value: Any,
                            currentTime: Long,
                            currentDuration: Long,
                        ) = currentDuration
                    },
                ).build(),
        )

        return caffeineCacheManager
    }

    @Bean
    fun lockProvider(): JdbcTemplateLockProvider {
        val config =
            JdbcTemplateLockProvider.Configuration
                .builder()
                .withJdbcTemplate(jdbcTemplate)
                .withTableName("shedlock")
                .withTimeZone(TimeZone.getTimeZone("UTC"))
                .build()
        return JdbcTemplateLockProvider(config)
    }
}

open class RequestContext(
    open val ipAddress: String?,
)
