package com.devspace.fairshareapi.features.groups.domain

import jakarta.persistence.*
import org.springframework.data.annotation.CreatedDate
import org.springframework.data.annotation.LastModifiedDate
import org.springframework.data.jpa.domain.support.AuditingEntityListener
import java.time.Instant
import java.time.LocalDate
import java.util.*

@Entity
@Table(name = "groups")
@EntityListeners(AuditingEntityListener::class)
class Group(
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(nullable = false, updatable = false)
    var id: UUID? = null,

    @Column(nullable = false, length = 80)
    var name: String,

    @Column(length = 300)
    var description: String? = null,

    @Column(nullable = false, length = 3)
    var currency: String,

    @Column(nullable = false)
    @Enumerated(EnumType.STRING)
    var status: GroupStatus = GroupStatus.ACTIVE,

    var endDate: LocalDate? = null,

    @Column(nullable = false, length = 6)
    var inviteCode: String,

    @Column(nullable = false)
    var inviteLinkToken: String, // Hashed token

    @Column(nullable = false)
    var createdBy: UUID,

    @CreatedDate
    @Column(nullable = false, updatable = false)
    var createdAt: Instant? = null,

    @LastModifiedDate
    @Column(nullable = false)
    var updatedAt: Instant? = null

)
