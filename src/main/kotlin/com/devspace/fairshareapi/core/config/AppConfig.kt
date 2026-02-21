package com.devspace.fairshareapi.core.config

import com.devspace.fairshareapi.core.currency.CurrencyProperties
import com.github.benmanes.caffeine.cache.Caffeine
import jakarta.servlet.http.HttpServletRequest
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.cache.CacheManager
import org.springframework.cache.annotation.EnableCaching
import org.springframework.cache.caffeine.CaffeineCacheManager
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Scope
import org.springframework.context.annotation.ScopedProxyMode
import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.web.client.RestClient
import org.springframework.web.context.WebApplicationContext
import java.net.http.HttpClient
import java.time.Duration

@Configuration
@EnableConfigurationProperties(CurrencyProperties::class)
@EnableCaching
class AppConfig(
    @param:Value($$"${app.exchange-rates.cache-ttl-minutes}")
    private val exchangeRateCacheTTLMins: Long
) {

    @Bean
    @Scope(value = WebApplicationContext.SCOPE_REQUEST, proxyMode = ScopedProxyMode.TARGET_CLASS)
    fun requestContext(request: HttpServletRequest): RequestContext {
        return RequestContext(ipAddress = request.remoteAddr)
    }

    @Bean
    fun restClient(): RestClient {
        val httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build()

        val requestFactory = JdkClientHttpRequestFactory(httpClient)
            .apply {
                setReadTimeout(Duration.ofSeconds(5))
            }

        return RestClient.builder()
            .requestFactory(requestFactory)
            .build()
    }

    @Bean
    fun cacheManager(): CacheManager {
        val caffeineCacheManager = CaffeineCacheManager()
        caffeineCacheManager.registerCustomCache(
            "exchangeRates", Caffeine.newBuilder()
                .expireAfterWrite(Duration.ofMinutes(exchangeRateCacheTTLMins))
                .build()
        )
        return caffeineCacheManager
    }
}

open class RequestContext(open val ipAddress: String?)
