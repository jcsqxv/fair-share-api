package com.devspace.fairshareapi.features.auth.domain

import jakarta.persistence.*
import java.time.Instant
import java.util.*

@Entity
@Table(name = "refresh_tokens")
class RefreshToken(
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(nullable = false, updatable = false)
    var id: UUID? = null,

    @Column(nullable = false, updatable = false)
    var userId: UUID,

    @Column(nullable = false, updatable = false, unique = true)
    var jti: UUID,

    @Column(nullable = false, updatable = false)
    var tokenHash: String,

    @Column(nullable = false, updatable = false)
    var expiresAt: Instant,

    var revokedAt: Instant? = null,

    @Column(nullable = false, updatable = false)
    var createdAt: Instant = Instant.now()

)
