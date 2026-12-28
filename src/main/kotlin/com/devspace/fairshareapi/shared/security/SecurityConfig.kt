package com.devspace.fairshareapi.shared.security

import com.devspace.fairshareapi.shared.logging.RequestReference
import com.devspace.fairshareapi.shared.ratelimit.IpRateLimitFilter
import com.devspace.fairshareapi.shared.ratelimit.RateLimiter
import com.devspace.fairshareapi.shared.ratelimit.UserRateLimitFilter
import com.devspace.fairshareapi.users.security.InternalJwtAuthenticationConverter
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter
import org.springframework.security.web.SecurityFilterChain
import org.springframework.web.cors.CorsConfiguration
import org.springframework.web.cors.CorsConfigurationSource
import org.springframework.web.cors.UrlBasedCorsConfigurationSource

@Configuration
@EnableWebSecurity
@EnableMethodSecurity(prePostEnabled = true)
class SecurityConfig(
    private val internalJwtAuthenticationConverter: InternalJwtAuthenticationConverter,
    private val jwtAuthenticationEntryPoint: JwtAuthenticationEntryPoint,
    private val jwtAccessDeniedHandler: JwtAccessDeniedHandler,
    private val rateLimiter: RateLimiter,
    private val currentUserProvider: CurrentUserProvider,
    @param:Value($$"${app.cors.allowed-origins}") private val allowedOrigins: List<String>,
    @param:Value($$"${springdoc.api-docs.enabled:true}") private val apiDocsEnabled: Boolean,
    @param:Value($$"${springdoc.swagger-ui.enabled:true}") private val swaggerUiEnabled: Boolean,
) {
    @Bean
    fun securityFilterChain(http: HttpSecurity): SecurityFilterChain {
        http
            // CSRF protection is off because nothing here is sent by the browser
            // automatically: sessions are stateless, there are no cookies or
            // form/basic login, and the bearer token is read only from the
            // Authorization header. Re-enable CSRF if authentication ever moves
            // to cookies. (CodeQL alert #1, dismissed as won't fix.)
            .csrf { it.disable() }
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .cors { it.configurationSource(corsConfigurationSource()) }
            .exceptionHandling {
                it.authenticationEntryPoint(jwtAuthenticationEntryPoint)
                it.accessDeniedHandler(jwtAccessDeniedHandler)
            }.authorizeHttpRequests {
                it
                    // Health and the host's probes; health shows no details
                    .requestMatchers("/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness")
                    .permitAll()
                    // Unsubscribe links in emails: the signed token stands in for a login
                    .requestMatchers(HttpMethod.POST, "/api/v1/email/unsubscribe")
                    .permitAll()
                    // The API description and Swagger UI, only where they are on: the dev profile
                    .requestMatchers(*publicDocPaths())
                    .permitAll()
                    .anyRequest()
                    .authenticated()
            }.oauth2ResourceServer {
                it.jwt { jwt ->
                    jwt.jwtAuthenticationConverter(internalJwtAuthenticationConverter)
                }
            }
            // Rate limits: by address before the token is read, then by person once it is
            .addFilterBefore(IpRateLimitFilter(rateLimiter), BearerTokenAuthenticationFilter::class.java)
            .addFilterAfter(UserRateLimitFilter(rateLimiter, currentUserProvider), BearerTokenAuthenticationFilter::class.java)
        return http.build()
    }

    private fun publicDocPaths(): Array<String> =
        listOfNotNull(
            if (apiDocsEnabled) "/v3/api-docs" else null,
            if (apiDocsEnabled) "/v3/api-docs/**" else null,
            if (swaggerUiEnabled) "/swagger-ui.html" else null,
            if (swaggerUiEnabled) "/swagger-ui/**" else null,
        ).toTypedArray()

    /**
     * Lets a browser app on one of [allowedOrigins] call the API. No credentials: the token
     * travels in the Authorization header, never in a cookie. Other origins are refused.
     */
    @Bean
    fun corsConfigurationSource(): CorsConfigurationSource =
        UrlBasedCorsConfigurationSource().apply {
            registerCorsConfiguration(
                "/**",
                CorsConfiguration().apply {
                    allowedOrigins = this@SecurityConfig.allowedOrigins.map { it.trim().trimEnd('/') }.filter { it.isNotEmpty() }
                    allowedMethods = listOf("GET", "POST", "PUT", "PATCH", "DELETE")
                    allowedHeaders = listOf(HttpHeaders.AUTHORIZATION, HttpHeaders.CONTENT_TYPE, "Idempotency-Key")
                    exposedHeaders = listOf(HttpHeaders.RETRY_AFTER, RequestReference.HEADER)
                    allowCredentials = false
                    maxAge = 3600
                },
            )
        }
}
