package com.devspace.fairshareapi.shared.logging

import com.devspace.fairshareapi.shared.security.JsonResponseWriter
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.apache.tomcat.util.http.InvalidParameterException
import org.slf4j.LoggerFactory
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter

/**
 * Gives every request a [RequestReference], on its log lines and in a response header. It comes before
 * security and the rate limits, so a refused request has one too.
 *
 * It also answers an error that no controller advice sees because a filter raised it, such as the database
 * being down while a token is checked. Left to the server, that error would be logged after the reference is gone.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class RequestReferenceFilter : OncePerRequestFilter() {
    private val log = LoggerFactory.getLogger(this::class.java)

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        chain: FilterChain,
    ) {
        // The server may pass the same request through again, to write an error page
        val reference =
            request.getAttribute(ATTRIBUTE) as? String
                ?: RequestReference.create().also { request.setAttribute(ATTRIBUTE, it) }

        RequestReference.within(reference) {
            response.setHeader(RequestReference.HEADER, reference)
            try {
                chain.doFilter(request, response)
            } catch (ex: InvalidParameterException) {
                // Its message quotes the parameter, which can be an unsubscribe token
                log.warn("Client error 400 ({}): a parameter can't be decoded", ex.javaClass.simpleName)
                if (!response.isCommitted) {
                    writeError(response, HttpStatus.BAD_REQUEST, "BAD_REQUEST", UNREADABLE_PARAMETER)
                }
            } catch (ex: Exception) {
                log.error("Unhandled exception in a filter: {}", ex.message, ex)
                // Too late for an error body: let the server break off the response
                if (response.isCommitted) throw ex
                writeError(
                    response,
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "INTERNAL_SERVER_ERROR",
                    "An unexpected error occurred",
                    reference,
                )
            }
        }
    }

    // Both run on after the first pass has ended and cleared the reference
    override fun shouldNotFilterErrorDispatch() = false

    override fun shouldNotFilterAsyncDispatch() = false

    private fun writeError(
        response: HttpServletResponse,
        status: HttpStatus,
        code: String,
        message: String,
        reference: String? = null,
    ) {
        // Keeps the headers, so a browser app may read the answer
        response.resetBuffer()
        JsonResponseWriter.writeError(status, response, code, message, reference)
    }

    companion object {
        const val UNREADABLE_PARAMETER = "A parameter in the address could not be read."
        private val ATTRIBUTE = "${RequestReferenceFilter::class.java.name}.reference"
    }
}
