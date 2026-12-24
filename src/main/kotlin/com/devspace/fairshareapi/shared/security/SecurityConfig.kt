package com.devspace.fairshareapi.shared.security

import com.devspace.fairshareapi.shared.ratelimit.IpRateLimitFilter
import com.devspace.fairshareapi.shared.ratelimit.RateLimiter
import com.devspace.fairshareapi.shared.ratelimit.UserRateLimitFilter
import com.devspace.fairshareapi.users.security.InternalJwtAuthenticationConverter
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpMethod
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter
import org.springframework.security.web.SecurityFilterChain

@Configuration
@EnableWebSecurity
@EnableMethodSecurity(prePostEnabled = true)
class SecurityConfig(
    private val internalJwtAuthenticationConverter: InternalJwtAuthenticationConverter,
    private val jwtAuthenticationEntryPoint: JwtAuthenticationEntryPoint,
    private val jwtAccessDeniedHandler: JwtAccessDeniedHandler,
    private val rateLimiter: RateLimiter,
    private val currentUserProvider: CurrentUserProvider,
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
            .exceptionHandling {
                it.authenticationEntryPoint(jwtAuthenticationEntryPoint)
                it.accessDeniedHandler(jwtAccessDeniedHandler)
            }.authorizeHttpRequests {
                it
                    .requestMatchers("/actuator/health")
                    .permitAll()
                    // Unsubscribe links in emails (FS-041): the signed token stands in for a login
                    .requestMatchers(HttpMethod.POST, "/api/v1/email/unsubscribe")
                    .permitAll()
                    .anyRequest()
                    .authenticated()
            }.oauth2ResourceServer {
                it.jwt { jwt ->
                    jwt.jwtAuthenticationConverter(internalJwtAuthenticationConverter)
                }
            }
            // Rate limits (FS-059): by address before the token is read, then by person once it is
            .addFilterBefore(IpRateLimitFilter(rateLimiter), BearerTokenAuthenticationFilter::class.java)
            .addFilterAfter(UserRateLimitFilter(rateLimiter, currentUserProvider), BearerTokenAuthenticationFilter::class.java)
        return http.build()
    }
}
