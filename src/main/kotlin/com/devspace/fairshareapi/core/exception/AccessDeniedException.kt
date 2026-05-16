package com.devspace.fairshareapi.core.exception

class AccessDeniedException(
    message: String = "Access denied"
) : RuntimeException(message)
