package com.devspace.fairshareapi.shared.exception

data class ErrorResponse(
    val error: ErrorBody,
)

data class ErrorBody(
    val code: String,
    val message: String,
    val details: List<ErrorDetail> = emptyList(),
)

data class ErrorDetail(
    val field: String?,
    val message: String,
)
