package com.devspace.fairshareapi.shared.exception

class UnauthorizedException(
    message: String = "Unauthorized to perform this action",
) : RuntimeException(message)
