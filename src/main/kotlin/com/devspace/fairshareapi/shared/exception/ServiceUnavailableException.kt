package com.devspace.fairshareapi.shared.exception

class ServiceUnavailableException(
    val code: String = "SERVICE_UNAVAILABLE",
    message: String,
) : RuntimeException(message)
