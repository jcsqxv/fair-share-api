package com.devspace.fairshareapi.shared.openapi

import com.devspace.fairshareapi.shared.exception.ErrorResponse
import io.swagger.v3.core.converter.ModelConverters
import io.swagger.v3.oas.models.Components
import io.swagger.v3.oas.models.OpenAPI
import io.swagger.v3.oas.models.info.Info
import io.swagger.v3.oas.models.media.Content
import io.swagger.v3.oas.models.media.MediaType
import io.swagger.v3.oas.models.media.Schema
import io.swagger.v3.oas.models.responses.ApiResponse
import io.swagger.v3.oas.models.security.SecurityRequirement
import io.swagger.v3.oas.models.security.SecurityScheme
import org.springdoc.core.customizers.OpenApiCustomizer
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/** Describes money in the API's fields: amounts are whole numbers in the currency's minor units. */
const val MINOR_UNITS =
    "Money in the currency's minor units, as a whole number: 1050 is 10.50 GHS or USD. " +
        "A currency without minor units, such as JPY, counts whole units."

/**
 * What the generated API description can't tell by itself: the bearer-token login, the
 * error body every failure shares, and the statuses any endpoint can answer with.
 */
@Configuration
class OpenApiConfig {
    @Bean
    fun fairShareOpenApi(): OpenAPI =
        OpenAPI()
            .info(
                Info()
                    .title("FairShare API")
                    .version("v1")
                    .description(
                        "Shared expenses and balances for groups. Every endpoint needs a Keycloak access token " +
                            "unless marked otherwise. Lists are paged with `page` (from 0) and `size` " +
                            "(20 by default; at most 50, or 100 for audit logs), and some take `sort=field,asc|desc`. " +
                            "Every response has an `X-Request-Reference` header, such as `7KQ2-MX9D`, which finds the " +
                            "request in the API's logs.",
                    ),
            ).components(
                Components().addSecuritySchemes(
                    BEARER,
                    SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT"),
                ),
            ).addSecurityItem(SecurityRequirement().addList(BEARER))

    /** Adds the shared error body, and the statuses any endpoint can answer with, to every operation. */
    @Bean
    fun errorResponses(): OpenApiCustomizer =
        OpenApiCustomizer { openApi ->
            val schemas = ModelConverters.getInstance().readAll(ErrorResponse::class.java)
            schemas.forEach { (name, schema) -> openApi.components.addSchemas(name, schema) }
            val error =
                Content().addMediaType(
                    "application/json",
                    MediaType().schema(Schema<Any>().`$ref`("#/components/schemas/ErrorResponse")),
                )
            openApi.paths.values.flatMap { it.readOperations() }.forEach { operation ->
                val public = operation.security?.isEmpty() == true
                COMMON_ERRORS
                    .filterKeys { !(public && it in AUTH_ERRORS) }
                    .forEach { (status, description) ->
                        val existing = operation.responses[status]
                        if (existing == null) {
                            operation.responses.addApiResponse(status, ApiResponse().description(description).content(error))
                        } else if (existing.content == null) {
                            existing.content(error)
                        }
                    }
            }
        }

    private companion object {
        const val BEARER = "bearerAuth"

        val AUTH_ERRORS = setOf("401", "403")

        val COMMON_ERRORS =
            linkedMapOf(
                "400" to
                    "The request breaks a rule: `VALIDATION_ERROR` lists the fields in `details`; other codes " +
                    "name the rule, such as `ARCHIVED_GROUP`, `UNSETTLED_BALANCE` or `INVALID_STATE_TRANSITION`.",
                "401" to "No valid access token: `UNAUTHORIZED`.",
                "403" to "Not allowed for this person, such as a non-member or non-admin: `ACCESS_DENIED`.",
                "404" to "Not found, or not visible to this person: a `*_NOT_FOUND` code.",
                "429" to "Too many requests: `RATE_LIMITED`. The `Retry-After` header gives the seconds to wait.",
                "500" to "An unexpected error: `INTERNAL_SERVER_ERROR`. `reference` finds it in the API's logs.",
            )
    }
}
