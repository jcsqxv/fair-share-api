package com.devspace.fairshareapi.groups.domain

import com.devspace.fairshareapi.shared.UUIDv7
import com.devspace.fairshareapi.users.domain.User
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.FetchType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.Table
import java.time.Instant
import java.util.UUID

@Entity
@Table(name = "group_members")
class GroupMember(
    @Id
    @Column(nullable = false, updatable = false)
    val id: UUID = UUIDv7.randomUUID(),
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "group_id", nullable = false, updatable = false)
    val group: Group,
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, updatable = false)
    val user: User,
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    var role: MemberRole,
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    var status: MemberStatus,
    @Column(nullable = false, updatable = false)
    val joinedAt: Instant = Instant.now(),
    var leftAt: Instant? = null,
)
