package com.devspace.fairshareapi.core.security.jwt

import com.devspace.fairshareapi.core.security.JsonResponseWriter
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpStatus
import org.springframework.security.core.AuthenticationException
import org.springframework.security.web.AuthenticationEntryPoint
import org.springframework.stereotype.Component

@Component
class JwtAuthenticationEntryPoint : AuthenticationEntryPoint {
    override fun commence(
        request: HttpServletRequest,
        response: HttpServletResponse,
        authException: AuthenticationException
    ) {
        JsonResponseWriter.Companion.writeError(
            status = HttpStatus.UNAUTHORIZED,
            response = response,
            code = "UNAUTHORIZED",
            message = "Authentication required"
        )
    }
}
