package com.devspace.fairshareapi.core.security.oauth


import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.security.core.AuthenticationException
import java.io.PrintWriter
import java.io.StringWriter

class OAuth2AuthenticationFailureHandlerTest {

    private lateinit var handler: OAuth2AuthenticationFailureHandler
    private val request: HttpServletRequest = mock()
    private val response: HttpServletResponse = mock()
    private val writer = StringWriter()

    @BeforeEach
    fun setup() {
        handler = OAuth2AuthenticationFailureHandler()
        whenever(response.writer).thenReturn(PrintWriter(writer))
    }

    @Test
    fun `onAuthenticationFailure writes 400 error response`() {
        val exception: AuthenticationException = mock()

        handler.onAuthenticationFailure(request, response, exception)

        verify(response).status = 400
        verify(response).contentType = "application/json"
    }
}
