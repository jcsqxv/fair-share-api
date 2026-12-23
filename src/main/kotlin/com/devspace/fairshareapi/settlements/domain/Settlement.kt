package com.devspace.fairshareapi.settlements.domain

import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.shared.domain.BaseEntity
import com.devspace.fairshareapi.users.domain.User
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EntityListeners
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.FetchType
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.Table
import org.springframework.data.annotation.CreatedDate
import org.springframework.data.jpa.domain.support.AuditingEntityListener
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

@Entity
@Table(name = "settlements")
@EntityListeners(AuditingEntityListener::class)
class Settlement(
    @Column(name = "group_id", nullable = false)
    var groupId: UUID,
    @Column(name = "payer_id", nullable = false)
    var payerId: UUID,
    @Column(name = "recipient_id", nullable = false)
    var recipientId: UUID,
    @Column(nullable = false)
    var amount: Long,
    @Column(nullable = false)
    @Enumerated(EnumType.STRING)
    var status: SettlementStatus = SettlementStatus.PENDING,
    @Column(nullable = false)
    @Enumerated(EnumType.STRING)
    var proofType: ProofType,
    // A storage key, never a link: links expire, so each response signs a fresh one
    @Column(name = "proof_key")
    var proofKey: String? = null,
    @Column(length = 200)
    var proofReference: String? = null,
    @Column(columnDefinition = "TEXT")
    var note: String? = null,
    @Column(length = 500)
    var disputeReason: String? = null,
    @Column(nullable = false)
    var settledAt: LocalDate = LocalDate.now(),
    @CreatedDate
    @Column(nullable = false, updatable = false)
    var createdAt: Instant = Instant.now(),
    var resolvedAt: Instant? = null,
) : BaseEntity() {
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "group_id", insertable = false, updatable = false)
    lateinit var group: Group

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "payer_id", insertable = false, updatable = false)
    lateinit var payer: User

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "recipient_id", insertable = false, updatable = false)
    lateinit var recipient: User
}
