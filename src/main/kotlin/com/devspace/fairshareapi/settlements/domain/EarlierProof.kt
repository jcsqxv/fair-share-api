package com.devspace.fairshareapi.settlements.domain

import com.devspace.fairshareapi.shared.domain.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Table
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** A payment's proof that was disputed and followed by a new one, with the reason. The latest is on the [Settlement]. */
@Entity
@Table(name = "settlement_earlier_proofs")
class EarlierProof(
    @Column(nullable = false, updatable = false)
    val settlementId: UUID,
    @Column(nullable = false, updatable = false)
    @Enumerated(EnumType.STRING)
    val proofType: ProofType,
    @Column(updatable = false)
    val proofKey: String?,
    @Column(updatable = false, length = 200)
    val proofReference: String?,
    @Column(updatable = false, columnDefinition = "TEXT")
    val note: String?,
    @Column(nullable = false, updatable = false)
    val settledAt: LocalDate,
    @Column(nullable = false, updatable = false)
    val sentAt: Instant,
    @Column(nullable = false, updatable = false, length = 500)
    val disputeReason: String,
    @Column(nullable = false, updatable = false)
    val disputedAt: Instant,
) : BaseEntity()
