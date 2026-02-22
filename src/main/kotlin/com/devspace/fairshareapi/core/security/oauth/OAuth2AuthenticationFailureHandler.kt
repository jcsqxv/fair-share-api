package com.devspace.fairshareapi.core.security.oauth

import com.devspace.fairshareapi.core.security.SecurityUtils
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.security.core.AuthenticationException
import org.springframework.security.web.authentication.AuthenticationFailureHandler
import org.springframework.stereotype.Component

@Component
class OAuth2AuthenticationFailureHandler: AuthenticationFailureHandler {

    private val logger = LoggerFactory.getLogger(this::class.java)

    override fun onAuthenticationFailure(
        request: HttpServletRequest,
        response: HttpServletResponse,
        exception: AuthenticationException
    ) {
        logger.debug("OAuth Authentication error: ${exception.message}", exception)
        SecurityUtils.writeAuthExceptionResponse(
            status = HttpStatus.BAD_REQUEST,
            response = response,
            code = "BUSINESS_RULE_VIOLATION",
            message = "OAuth2 authentication failed"
        )
    }
}
