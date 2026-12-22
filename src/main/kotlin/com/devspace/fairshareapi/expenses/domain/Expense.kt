package com.devspace.fairshareapi.expenses.domain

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
import org.hibernate.annotations.SQLRestriction
import org.springframework.data.annotation.CreatedDate
import org.springframework.data.annotation.LastModifiedDate
import org.springframework.data.jpa.domain.support.AuditingEntityListener
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

@Entity
@Table(name = "expenses")
@SQLRestriction("deleted_at IS NULL")
@EntityListeners(AuditingEntityListener::class)
class Expense(
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "group_id", nullable = false, updatable = false)
    val group: Group,
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "payer_id", nullable = false)
    var payer: User,
    @Column(nullable = false, length = 120)
    var title: String,
    @Column(nullable = false)
    var amount: Long,
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    var splitType: SplitType,
    @Column(length = 50)
    var category: String?,
    @Column(nullable = false)
    var expenseDate: LocalDate = LocalDate.now(),
    @Column(columnDefinition = "TEXT")
    var notes: String?,
    // The uploaded receipt's storage key; responses show a presigned link, never the key
    @Column(length = 255)
    var receiptKey: String? = null,
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "created_by", nullable = false, updatable = false)
    val createdBy: User,
    @CreatedDate
    @Column(nullable = false, updatable = false)
    var createdAt: Instant = Instant.now(),
    @LastModifiedDate
    @Column(nullable = false)
    var updatedAt: Instant = Instant.now(),
    var deletedAt: Instant? = null,
    // What was entered, and the market rate (with its date) that converted it into [amount]
    @Column(nullable = false, length = 3)
    var originalCurrency: String = group.currency,
    @Column(nullable = false)
    var originalAmount: Long = amount,
    @Column(nullable = false, precision = 24, scale = 10)
    var exchangeRate: BigDecimal = BigDecimal.ONE,
    @Column(nullable = false)
    var rateDate: LocalDate = expenseDate,
) : BaseEntity()
