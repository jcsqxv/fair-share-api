package com.devspace.fairshareapi.core.exception

class ServiceUnavailableException(
    val code: String = "SERVICE_UNAVAILABLE",
    message: String
) : RuntimeException(message)
