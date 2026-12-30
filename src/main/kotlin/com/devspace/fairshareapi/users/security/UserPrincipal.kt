package com.devspace.fairshareapi.users.security

import org.springframework.security.core.GrantedAuthority
import org.springframework.security.core.userdetails.UserDetails
import java.util.UUID

/**
 * The signed-in person as a Spring Security principal: only their id and email, as it outlives the request.
 *
 * Placed on [org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken.details]
 * by [InternalJwtAuthenticationConverter] so downstream services can extract the
 * authenticated user's internal ID without an additional database lookup.
 */
class UserPrincipal(
    private val userId: UUID,
    private val email: String,
    private val authorities: Collection<GrantedAuthority> = emptyList(),
) : UserDetails {
    fun getUserId(): UUID = userId

    override fun getAuthorities(): Collection<GrantedAuthority> = authorities

    override fun getPassword(): String? = null

    override fun getUsername(): String = email

    override fun isAccountNonExpired(): Boolean = true

    override fun isAccountNonLocked(): Boolean = true

    override fun isCredentialsNonExpired(): Boolean = true

    override fun isEnabled(): Boolean = true
}
