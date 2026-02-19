package com.devspace.fairshareapi.features.expenses.domain

import jakarta.persistence.*
import org.hibernate.annotations.SQLRestriction
import org.springframework.data.annotation.CreatedDate
import org.springframework.data.annotation.LastModifiedDate
import org.springframework.data.jpa.domain.support.AuditingEntityListener
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.*

@Entity
@Table(name = "expenses")
@SQLRestriction("deleted_at IS NULL")
@EntityListeners(AuditingEntityListener::class)
class Expense(
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(nullable = false, updatable = false)
    var id: UUID? = null,

    @Column(nullable = false)
    var groupId: UUID,

    @Column(nullable = false)
    var payerId: UUID,

    @Column(nullable = false, length = 120)
    var title: String,

    @Column(nullable = false, precision = 12, scale = 2)
    var amount: BigDecimal,

    @Column(nullable = false)
    @Enumerated(EnumType.STRING)
    var splitType: SplitType,

    @Column(length = 50)
    var category: String? = null,

    @Column(nullable = false)
    var expenseDate: LocalDate = LocalDate.now(),

    @Column(length = 500)
    var notes: String? = null,

    var receiptUrl: String? = null,

    @Column(nullable = false)
    var createdBy: UUID,

    @CreatedDate
    @Column(nullable = false, updatable = false)
    var createdAt: Instant? = null,

    @LastModifiedDate
    @Column(nullable = false)
    var updatedAt: Instant? = null,

    var deletedAt: Instant? = null
)
