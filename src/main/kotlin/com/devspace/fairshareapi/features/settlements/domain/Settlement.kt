package com.devspace.fairshareapi.features.settlements.domain

import jakarta.persistence.*
import org.springframework.data.annotation.CreatedDate
import org.springframework.data.jpa.domain.support.AuditingEntityListener
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.*

@Entity
@Table(name = "settlements")
@EntityListeners(AuditingEntityListener::class)
class Settlement(
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(nullable = false, updatable = false)
    var id: UUID? = null,

    @Column(nullable = false)
    var groupId: UUID,

    @Column(nullable = false)
    var payerId: UUID,

    @Column(nullable = false)
    var recipientId: UUID,

    @Column(nullable = false, precision = 12, scale = 2)
    var amount: BigDecimal,

    @Column(nullable = false)
    @Enumerated(EnumType.STRING)
    var status: SettlementStatus = SettlementStatus.PENDING,

    @Column(nullable = false)
    @Enumerated(EnumType.STRING)
    var proofType: ProofType,

    var proofImageUrl: String? = null,

    @Column(length = 200)
    var proofReference: String? = null,

    @Column(length = 300)
    var note: String? = null,

    @Column(length = 500)
    var disputeReason: String? = null,

    @Column(nullable = false)
    var settledAt: LocalDate = LocalDate.now(),

    @CreatedDate
    @Column(nullable = false, updatable = false)
    var createdAt: Instant? = null,

    var resolvedAt: Instant? = null

)
