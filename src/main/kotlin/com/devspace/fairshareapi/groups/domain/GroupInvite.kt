package com.devspace.fairshareapi.groups.domain

import com.devspace.fairshareapi.shared.UUIDv7
import com.devspace.fairshareapi.users.domain.User
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EntityListeners
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.FetchType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.Table
import org.springframework.data.annotation.CreatedDate
import org.springframework.data.annotation.LastModifiedDate
import org.springframework.data.jpa.domain.support.AuditingEntityListener
import java.time.Instant
import java.util.UUID

@Entity
@Table(name = "group_invites")
@EntityListeners(AuditingEntityListener::class)
class GroupInvite(
    @Id
    @Column(nullable = false, updatable = false)
    val id: UUID = UUIDv7.randomUUID(),
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "group_id", nullable = false, updatable = false)
    val group: Group,
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20, updatable = false)
    val duration: InviteCodeDuration,
    @Column(nullable = false, length = 22, updatable = false)
    val code: String,
    @Column(nullable = false)
    var expiresAt: Instant,
    @Column(nullable = false)
    var useCount: Int = 0,
    @Column(nullable = false)
    var active: Boolean = false,
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "created_by", nullable = false, updatable = false)
    val createdBy: User,
    @CreatedDate
    @Column(nullable = false, updatable = false)
    var createdAt: Instant = Instant.now(),
    @LastModifiedDate
    @Column(nullable = false)
    var updatedAt: Instant = Instant.now(),
)
