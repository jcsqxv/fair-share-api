package com.devspace.fairshareapi.core.config

import com.devspace.fairshareapi.core.security.jwt.JwtAccessDeniedHandler
import com.devspace.fairshareapi.core.security.jwt.JwtAuthenticationEntryPoint
import com.devspace.fairshareapi.core.security.jwt.JwtAuthenticationFilter
import com.devspace.fairshareapi.core.security.oauth.OAuth2AuthenticationFailureHandler
import com.devspace.fairshareapi.core.security.oauth.OAuth2AuthenticationSuccessHandler
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.security.authentication.AuthenticationManager
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
class SecurityConfig(
    private val jwtAuthenticationFilter: JwtAuthenticationFilter,
    private val jwtAuthenticationEntryPoint: JwtAuthenticationEntryPoint,
    private val jwtAccessDeniedHandler: JwtAccessDeniedHandler,
    private val oAuth2AuthenticationSuccessHandler: OAuth2AuthenticationSuccessHandler,
    private val oAuth2AuthenticationFailureHandler: OAuth2AuthenticationFailureHandler
) {

    private val whitelist: List<String> = listOf(
        "/api/v1/auth/**",
        "/api/v1/invitations/accept",
        "/api/v1/groups/join",
        "/api/v1/groups/join-link",
    )

    @Bean
    fun securityFilterChain(http: HttpSecurity): SecurityFilterChain {
        return http
            .csrf { it.disable() }
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED) }
            .authorizeHttpRequests { req ->
                req.requestMatchers(*whitelist.toTypedArray()).permitAll()
                req.anyRequest().authenticated()
            }
            .exceptionHandling { ex ->
                ex.accessDeniedHandler(jwtAccessDeniedHandler)
                ex.authenticationEntryPoint(jwtAuthenticationEntryPoint)
            }
            .oauth2Login { oa ->
                oa.successHandler(oAuth2AuthenticationSuccessHandler)
                oa.failureHandler(oAuth2AuthenticationFailureHandler)
                oa.authorizationEndpoint {
                    it.baseUri("/api/v1/auth/oauth2")
                }
                oa.redirectionEndpoint {
                    it.baseUri("/api/v1/auth/oauth2/google/callback")
                }
            }
            .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter::class.java)
            .build()
    }

    @Bean
    fun authenticationManager(config: AuthenticationConfiguration): AuthenticationManager {
        return config.authenticationManager
    }
}
