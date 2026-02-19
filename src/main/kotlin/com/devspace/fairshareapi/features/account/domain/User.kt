package com.devspace.fairshareapi.features.account.domain

import jakarta.persistence.*
import org.springframework.data.annotation.CreatedDate
import org.springframework.data.jpa.domain.support.AuditingEntityListener
import java.time.Instant
import java.util.*

@Entity
@Table(name = "users")
@EntityListeners(AuditingEntityListener::class)
class User(
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(nullable = false, updatable = false)
    var id: UUID? = null,

    @Column(nullable = false)
    var email: String,

    var passwordHash: String? = null,

    @Column(nullable = false, length = 60)
    var displayName: String,

    var avatarUrl: String? = null,

    @Column(nullable = false, length = 3)
    var defaultCurrency: String = "USD",

    @CreatedDate
    @Column(nullable = false, updatable = false)
    var createdAt: Instant? = null

)
