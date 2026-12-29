package com.devspace.fairshareapi

import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.test.context.bean.override.mockito.MockitoBean

/**
 * [BasePostgresTest] with a mocked [JwtDecoder], so tests choose what a token decodes to. MockMvc is here, also
 * for the tests that don't use it, so that all of them share one context.
 */
@AutoConfigureMockMvc
abstract class BaseIntegrationTest : BasePostgresTest() {
    @MockitoBean
    lateinit var jwtDecoder: JwtDecoder
}
