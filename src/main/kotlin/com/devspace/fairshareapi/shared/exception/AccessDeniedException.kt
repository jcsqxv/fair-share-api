package com.devspace.fairshareapi.shared.exception

class AccessDeniedException(
    message: String = "Access denied",
) : RuntimeException(message)
