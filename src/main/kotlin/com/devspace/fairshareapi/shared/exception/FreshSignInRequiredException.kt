package com.devspace.fairshareapi.shared.exception

/** For what can't be undone: the person has to show again that it's them, and then ask again. */
class FreshSignInRequiredException : RuntimeException("Confirm it's you by signing in again, then try once more.") {
    val code: String = "FRESH_SIGN_IN_REQUIRED"
}
