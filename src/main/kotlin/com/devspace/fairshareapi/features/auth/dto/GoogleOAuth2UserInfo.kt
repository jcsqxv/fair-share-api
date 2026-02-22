package com.devspace.fairshareapi.features.auth.dto

data class GoogleOAuth2UserInfo(
    val id: String,
    val email: String?,
    val name: String?,
    val avatarUrl: String?
) {
    constructor(attributes: Map<String, Any>) : this(
        id = attributes["sub"] as String,
        email = attributes["email"] as? String,
        name = attributes["name"] as? String,
        avatarUrl = attributes["picture"] as? String
    )
}
