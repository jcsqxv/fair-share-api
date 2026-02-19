package com.devspace.fairshareapi.features.groups.domain

import jakarta.persistence.*
import org.springframework.data.annotation.CreatedDate
import org.springframework.data.jpa.domain.support.AuditingEntityListener
import java.time.Instant
import java.util.*

@Entity
@Table(name = "invitations")
@EntityListeners(AuditingEntityListener::class)
class Invitation(
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(nullable = false, updatable = false)
    var id: UUID? = null,

    @ManyToOne(optional = false)
    @JoinColumn(name = "group_id")
    var group: Group,

    @Column(nullable = false)
    var invitedBy: UUID,

    @Column(nullable = false)
    var invitedEmail: String,

    @Column(nullable = false)
    var token: String, // Hashed token

    @Column(nullable = false)
    var expiresAt: Instant,

    @Column(nullable = false)
    @Enumerated(EnumType.STRING)
    var status: InvitationStatus = InvitationStatus.PENDING,

    @CreatedDate
    @Column(nullable = false, updatable = false)
    var createdAt: Instant? = null

)
