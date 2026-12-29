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
    // The latest one; it stays when the payment goes on
    @Column(length = 500)
    var disputeReason: String? = null,
    @Column(nullable = false)
    var settledAt: LocalDate = LocalDate.now(),
    @CreatedDate
    @Column(nullable = false, updatable = false)
    var createdAt: Instant = Instant.now(),
    var resolvedAt: Instant? = null,
) : BaseEntity() {
    /** When the latest proof was sent, if it isn't the first one. */
    var proofSentAt: Instant? = null
        protected set

    /** When the latest reason was given, once the payment was confirmed or cancelled after that dispute. */
    @Column(name = "disputed_at")
    protected var disputedBeforeAt: Instant? = null

    /** When a dispute was closed, for good. Written only by SQL, for all of a payer's disputes at once. */
    @Column(insertable = false, updatable = false)
    var closedAt: Instant? = null
        protected set

    /** Still waiting for one of the two people. */
    val isOpen: Boolean
        get() = status == SettlementStatus.PENDING || (status == SettlementStatus.DISPUTED && closedAt == null)

    /** When the latest proof was disputed, if it was. */
    val disputedAt: Instant?
        get() = if (status == SettlementStatus.DISPUTED) resolvedAt else disputedBeforeAt

    fun resolve(
        to: SettlementStatus,
        at: Instant,
    ) {
        if (status == SettlementStatus.DISPUTED) disputedBeforeAt = resolvedAt
        status = to
        resolvedAt = at
    }

    /** Replaces the disputed proof, which is returned to be kept, and waits for the recipient again. */
    fun sendProof(
        type: ProofType,
        key: String?,
        reference: String?,
        note: String?,
        settledAt: LocalDate,
        at: Instant,
    ): EarlierProof {
        val earlier =
            EarlierProof(
                settlementId = id,
                proofType = proofType,
                proofKey = proofKey,
                proofReference = proofReference,
                note = this.note,
                settledAt = this.settledAt,
                sentAt = proofSentAt ?: createdAt,
                disputeReason = checkNotNull(disputeReason),
                disputedAt = checkNotNull(disputedAt),
            )
        status = SettlementStatus.PENDING
        resolvedAt = null
        proofType = type
        proofKey = key
        proofReference = reference
        this.note = note
        this.settledAt = settledAt
        proofSentAt = at
        return earlier
    }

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
