package com.devspace.fairshareapi.shared.exception

import com.fasterxml.jackson.annotation.JsonInclude
import io.swagger.v3.oas.annotations.media.Schema

data class ErrorResponse(
    val error: ErrorBody,
)

data class ErrorBody(
    val code: String,
    val message: String,
    val details: List<ErrorDetail> = emptyList(),
    @field:Schema(
        description = "Only on an unexpected error (500): the request's reference, to pass on when reporting it.",
        example = "7KQ2-MX9D",
    )
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    val reference: String? = null,
)

data class ErrorDetail(
    val field: String?,
    val message: String,
)
