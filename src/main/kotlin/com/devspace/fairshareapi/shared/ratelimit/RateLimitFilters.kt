package com.devspace.fairshareapi.shared.ratelimit

import com.devspace.fairshareapi.shared.security.CurrentUserProvider
import com.devspace.fairshareapi.shared.security.JsonResponseWriter
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.web.filter.OncePerRequestFilter

/**
 * Limits each address, before the token is read (FS-059). The address is the one the forwarded
 * headers give, so it is only as trustworthy as the proxy setup in front of the API.
 */
class IpRateLimitFilter(
    private val rateLimiter: RateLimiter,
) : OncePerRequestFilter() {
    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        chain: FilterChain,
    ) {
        val retryAfter = rateLimiter.tryConsume(RateLimit.IP, request.remoteAddr)
        if (retryAfter != null) return tooManyRequests(response, retryAfter)
        chain.doFilter(request, response)
    }
}

/** Limits each logged-in person across the API, and their attempts to join a group (FS-059). */
class UserRateLimitFilter(
    private val rateLimiter: RateLimiter,
    private val currentUserProvider: CurrentUserProvider,
) : OncePerRequestFilter() {
    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        chain: FilterChain,
    ) {
        val userId = currentUserProvider.getAuthenticatedUserId()?.toString()
        if (userId != null) {
            val retryAfter =
                rateLimiter.tryConsume(RateLimit.USER, userId)
                    ?: if (isJoin(request)) rateLimiter.tryConsume(RateLimit.JOIN, userId) else null
            if (retryAfter != null) return tooManyRequests(response, retryAfter)
        }
        chain.doFilter(request, response)
    }

    private fun isJoin(request: HttpServletRequest) =
        request.method == "POST" && request.requestURI.removePrefix(request.contextPath).trimEnd('/') == JOIN_PATH

    private companion object {
        const val JOIN_PATH = "/api/v1/groups/join"
    }
}

private fun tooManyRequests(
    response: HttpServletResponse,
    retryAfterSeconds: Long,
) {
    response.setHeader(HttpHeaders.RETRY_AFTER, retryAfterSeconds.toString())
    JsonResponseWriter.writeError(
        HttpStatus.TOO_MANY_REQUESTS,
        response,
        "RATE_LIMITED",
        "Too many requests. Try again in $retryAfterSeconds seconds.",
    )
}
