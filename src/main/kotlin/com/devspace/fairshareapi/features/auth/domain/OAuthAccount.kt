package com.devspace.fairshareapi.features.auth.domain

import jakarta.persistence.*
import org.springframework.data.annotation.CreatedDate
import org.springframework.data.jpa.domain.support.AuditingEntityListener
import java.time.Instant
import java.util.*

@Entity
@Table(name = "oauth_accounts")
@EntityListeners(AuditingEntityListener::class)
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

    @CreatedDate
    @Column(nullable = false, updatable = false)
    var linkedAt: Instant? = null

)
