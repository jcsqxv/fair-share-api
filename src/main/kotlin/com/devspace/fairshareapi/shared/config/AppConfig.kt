package com.devspace.fairshareapi.shared.config

import com.github.benmanes.caffeine.cache.Caffeine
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
        // Today's and recent rates: the provider publishes once a working day
        caffeineCacheManager.registerCustomCache(
            "exchangeRates",
            Caffeine
                .newBuilder()
                .expireAfterWrite(Duration.ofMinutes(exchangeRateCacheTTLMins))
                .maximumSize(1_000)
                .build(),
        )
        // Rates for dates long past, which never change
        caffeineCacheManager.registerCustomCache(
            "historicalRates",
            Caffeine
                .newBuilder()
                .expireAfterWrite(Duration.ofDays(30))
                .maximumSize(10_000)
                .build(),
        )
        // The currencies the provider converts change only when one is withdrawn
        caffeineCacheManager.registerCustomCache(
            "supportedCurrencies",
            Caffeine
                .newBuilder()
                .expireAfterWrite(Duration.ofHours(24))
                .build(),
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
