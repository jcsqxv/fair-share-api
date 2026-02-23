package com.devspace.fairshareapi.core.exception

class AccessDeniedException(
    val code: String = "ACCESS_DENIED",
    message: String = "Access denied"
) : RuntimeException(message)
