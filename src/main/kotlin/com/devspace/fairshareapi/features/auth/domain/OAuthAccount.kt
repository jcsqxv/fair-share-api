package com.devspace.fairshareapi.features.auth.domain

import jakarta.persistence.*
import java.time.Instant
import java.util.*

@Entity
@Table(name = "oauth_accounts")
class OAuthAccount(
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(nullable = false, updatable = false)
    var id: UUID? = null,

    @Column(nullable = false)
    var userId: UUID,

    @Column(nullable = false, length = 50)
    var provider: String,

    @Column(nullable = false)
    var providerUserId: String,

    var email: String? = null,

    @Column(nullable = false)
    var linkedAt: Instant = Instant.now()

)
