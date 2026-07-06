package com.devspace.fairshareapi.users.domain

import com.devspace.fairshareapi.shared.UUIDv7
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.FetchType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.Table
import java.time.Instant
import java.util.UUID

@Entity
@Table(name = "external_identities")
class ExternalIdentity(
    @Id
    @Column(nullable = false, updatable = false)
    val id: UUID = UUIDv7.randomUUID(),
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, updatable = false)
    val user: User,
    @Column(name = "provider_name", nullable = false, length = 50)
    val providerName: String,
    @Column(name = "external_subject", nullable = false, length = 255)
    val externalSubject: String,
    @Column(name = "linked_at", nullable = false, updatable = false)
    val linkedAt: Instant = Instant.now(),
)
