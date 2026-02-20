package com.devspace.fairshareapi.core.security

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpHeaders
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter

@Component
class JwtAuthenticationFilter(
    private val jwtTokenProvider: JwtTokenProvider
) : OncePerRequestFilter() {

    private fun extractTokenFromRequest(request: HttpServletRequest): String? {
        val authorization = request.getHeader(HttpHeaders.AUTHORIZATION)
        return authorization?.takeIf { it.startsWith("Bearer ") }?.removePrefix("Bearer ")
    }

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain
    ) {
        val token = extractTokenFromRequest(request)
        if (token == null) {
            return filterChain.doFilter(request, response)
        } else {
            val validToken = jwtTokenProvider.validateToken(token)
            if (!validToken) {
                return filterChain.doFilter(request, response)
            }
            val userId = jwtTokenProvider.extractUserId(token)
            val authenticationToken = UsernamePasswordAuthenticationToken(
                userId,
                null,
                emptyList()
            )
            authenticationToken.details = WebAuthenticationDetailsSource().buildDetails(request)
            SecurityContextHolder.getContext().authentication = authenticationToken
        }
        filterChain.doFilter(request, response)
    }
}
