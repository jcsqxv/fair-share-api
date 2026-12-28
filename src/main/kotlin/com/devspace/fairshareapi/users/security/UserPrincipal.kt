package com.devspace.fairshareapi.users.security

import com.devspace.fairshareapi.users.domain.User
import org.springframework.security.core.GrantedAuthority
import org.springframework.security.core.userdetails.UserDetails
import java.util.UUID

/**
 * Wraps the internal [User] entity as a Spring Security principal.
 *
 * Placed on [org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken.details]
 * by [InternalJwtAuthenticationConverter] so downstream services can extract the
 * authenticated user's internal ID without an additional database lookup.
 */
class UserPrincipal(
    private val user: User,
    private val authorities: Collection<GrantedAuthority> = emptyList(),
) : UserDetails {
    fun getUserId(): UUID = user.id

    override fun getAuthorities(): Collection<GrantedAuthority> = authorities

    override fun getPassword(): String? = null

    override fun getUsername(): String = user.email

    override fun isAccountNonExpired(): Boolean = true

    override fun isAccountNonLocked(): Boolean = true

    override fun isCredentialsNonExpired(): Boolean = true

    override fun isEnabled(): Boolean = true
}
