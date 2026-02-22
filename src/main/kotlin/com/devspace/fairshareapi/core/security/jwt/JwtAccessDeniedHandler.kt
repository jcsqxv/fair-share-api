package com.devspace.fairshareapi.core.security.jwt

import com.devspace.fairshareapi.core.security.JsonResponseWriter
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpStatus
import org.springframework.security.access.AccessDeniedException
import org.springframework.security.web.access.AccessDeniedHandler
import org.springframework.stereotype.Component

@Component
class JwtAccessDeniedHandler : AccessDeniedHandler {
    override fun handle(
        request: HttpServletRequest,
        response: HttpServletResponse,
        accessDeniedException: AccessDeniedException
    ) {
        JsonResponseWriter.Companion.writeError(
            status = HttpStatus.FORBIDDEN,
            response = response,
            code = "ACCESS_DENIED",
            message = "Access denied"
        )
    }
}
