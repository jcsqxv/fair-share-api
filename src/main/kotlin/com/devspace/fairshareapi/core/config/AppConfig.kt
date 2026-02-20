package com.devspace.fairshareapi.core.config

import com.devspace.fairshareapi.core.currency.CurrencyProperties
import com.github.benmanes.caffeine.cache.Caffeine
import jakarta.servlet.http.HttpServletRequest
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.cache.CacheManager
import org.springframework.cache.annotation.EnableCaching
import org.springframework.cache.caffeine.CaffeineCacheManager
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Scope
import org.springframework.context.annotation.ScopedProxyMode
import org.springframework.web.client.RestClient
import org.springframework.web.context.WebApplicationContext
import java.util.concurrent.TimeUnit

@Configuration
@EnableConfigurationProperties(CurrencyProperties::class)
@EnableCaching
class AppConfig {

    @Bean
    @Scope(value = WebApplicationContext.SCOPE_REQUEST, proxyMode = ScopedProxyMode.TARGET_CLASS)
    fun requestContext(request: HttpServletRequest): RequestContext {
        return RequestContext(ipAddress = request.remoteAddr)
    }

    @Bean
    fun restClient(): RestClient {
        return RestClient.create()
    }

    @Bean
    fun cacheManager(): CacheManager {
        val caffeineCacheManager = CaffeineCacheManager()
        caffeineCacheManager.registerCustomCache(
            "exchangeRates", Caffeine.newBuilder()
                .expireAfterWrite(1, TimeUnit.HOURS)
                .build()
        )
        return caffeineCacheManager
    }
}

open class RequestContext(open val ipAddress: String?)
