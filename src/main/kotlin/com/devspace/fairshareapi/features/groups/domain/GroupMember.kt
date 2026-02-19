package com.devspace.fairshareapi.features.groups.domain

import jakarta.persistence.*
import java.time.Instant
import java.util.*

@Entity
@Table(name = "group_members")
class GroupMember(
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(nullable = false, updatable = false)
    var id: UUID? = null,

    @ManyToOne(optional = false)
    @JoinColumn(name = "group_id")
    var group: Group,

    @Column(nullable = false)
    var userId: UUID,

    @Column(nullable = false)
    @Enumerated(EnumType.STRING)
    var role: GroupMemberRole,

    @Column(nullable = false)
    @Enumerated(EnumType.STRING)
    var status: GroupMemberStatus,

    @Column(length = 40)
    var nickname: String? = null,

    var joinedAt: Instant? = null,

    var leftAt: Instant? = null,

    var invitedBy: UUID? = null

)
