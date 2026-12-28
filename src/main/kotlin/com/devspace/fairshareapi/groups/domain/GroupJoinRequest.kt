package com.devspace.fairshareapi.groups.domain

import com.devspace.fairshareapi.shared.domain.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Table
import java.time.Instant
import java.util.UUID

/** CANCELLED: the person who asked withdrew it before an admin decided. */
enum class JoinRequestStatus { PENDING, APPROVED, REJECTED, CANCELLED }

/** Someone asking, through an invite link, to join a group that needs an admin's approval. */
@Entity
@Table(name = "group_join_requests")
class GroupJoinRequest(
    @Column(nullable = false, updatable = false)
    val groupId: UUID,
    @Column(nullable = false, updatable = false)
    val userId: UUID,
    @Column(updatable = false)
    val inviteId: UUID?,
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var status: JoinRequestStatus = JoinRequestStatus.PENDING,
    @Column(nullable = false, updatable = false)
    val createdAt: Instant = Instant.now(),
    var decidedAt: Instant? = null,
    var decidedBy: UUID? = null,
) : BaseEntity() {
    fun decide(
        decision: JoinRequestStatus,
        by: UUID,
    ) {
        status = decision
        decidedAt = Instant.now()
        decidedBy = by
    }
}
