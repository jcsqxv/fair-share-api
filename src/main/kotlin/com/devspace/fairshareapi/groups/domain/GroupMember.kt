package com.devspace.fairshareapi.groups.domain


import com.devspace.fairshareapi.shared.UUIDv7
import com.devspace.fairshareapi.users.domain.User
import jakarta.persistence.*
import java.time.Instant
import java.util.*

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

    var leftAt: Instant? = null
)
