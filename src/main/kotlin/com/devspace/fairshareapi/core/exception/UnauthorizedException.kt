package com.devspace.fairshareapi.core.exception

class UnauthorizedException(
    message: String = "Unauthorized to perform this action"
) : RuntimeException(message)
