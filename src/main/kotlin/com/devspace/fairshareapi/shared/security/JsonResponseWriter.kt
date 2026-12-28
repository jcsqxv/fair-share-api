package com.devspace.fairshareapi.shared.security

import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType

class JsonResponseWriter {
    companion object {
        fun writeError(
            status: HttpStatus,
            response: HttpServletResponse,
            code: String,
            message: String,
            reference: String? = null,
        ) {
            val referenceField = if (reference == null) "" else ",\n        \"reference\": \"$reference\""
            response.status = status.value()
            response.contentType = MediaType.APPLICATION_JSON_VALUE
            response.writer.write(
                """
                {
                    "error": {
                        "code": "$code",
                        "message": "$message",
                        "details": []$referenceField
                    }
                }
                """.trimIndent(),
            )
        }

        fun writeSuccess(
            status: HttpStatus,
            response: HttpServletResponse,
            jsonBody: String,
        ) {
            response.status = status.value()
            response.contentType = MediaType.APPLICATION_JSON_VALUE
            response.writer.write(jsonBody)
        }
    }
}
