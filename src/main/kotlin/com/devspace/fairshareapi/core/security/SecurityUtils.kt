package com.devspace.fairshareapi.core.security

import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.security.core.context.SecurityContextHolder
import java.util.*

class SecurityUtils {
    companion object {
        fun getAuthenticatedUserId(): UUID? {
            return SecurityContextHolder.getContext().authentication?.principal as? UUID
        }

        fun writeAuthExceptionResponse(
            status: HttpStatus,
            response: HttpServletResponse,
            code: String,
            message: String
        ) {
            response.status = status.value()
            response.contentType = MediaType.APPLICATION_JSON_VALUE
            response.writer.write(
                """
                {
                    "error": {
                        "code": "$code",
                        "message": "$message",
                        "details": []
                    }
                }
                """.trimIndent()
            )
        }

        fun writeSuccessResponse(status: HttpStatus, response: HttpServletResponse, jsonBody: String) {
            response.status = status.value()
            response.contentType = MediaType.APPLICATION_JSON_VALUE
            response.writer.write(jsonBody)
        }
    }
}
