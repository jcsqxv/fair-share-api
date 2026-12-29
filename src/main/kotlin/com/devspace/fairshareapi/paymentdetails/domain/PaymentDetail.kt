package com.devspace.fairshareapi.paymentdetails.domain

import com.devspace.fairshareapi.shared.domain.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Table
import java.time.Instant
import java.util.UUID

enum class PaymentDetailKind { MOBILE_MONEY, BANK_ACCOUNT }

/** One place where a person gets paid. Its number and account name never go into a log, an audit entry or an email. */
@Entity
@Table(name = "payment_details")
class PaymentDetail(
    @Column(nullable = false, updatable = false)
    val userId: UUID,
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var kind: PaymentDetailKind,
    @Column(nullable = false, length = 40)
    var service: String,
    @Column(nullable = false, length = 34)
    var number: String,
    @Column(nullable = false, length = 80)
    var accountName: String,
    /** When it was added or last changed. */
    @Column(nullable = false)
    var changedAt: Instant,
) : BaseEntity()
