package com.devspace.fairshareapi

import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.test.context.bean.override.mockito.MockitoBean

/** [BasePostgresTest] with a mocked [JwtDecoder], so tests choose what a token decodes to. */
abstract class BaseIntegrationTest : BasePostgresTest() {
    @MockitoBean
    lateinit var jwtDecoder: JwtDecoder
}
