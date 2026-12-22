package com.devspace.fairshareapi.shared.exception

/** An Idempotency-Key the same user already sent with a different request (FS-058); answered with 422. */
class IdempotencyKeyReusedException(
    val code: String = "IDEMPOTENCY_KEY_REUSED",
    message: String = "This Idempotency-Key was already used with a different request. Send a new key for a new request.",
) : RuntimeException(message)
