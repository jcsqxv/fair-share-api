package com.devspace.fairshareapi.features.expenses.domain

import jakarta.persistence.*
import java.math.BigDecimal
import java.util.*

@Entity
@Table(name = "expense_splits")
class ExpenseSplit(
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(nullable = false, updatable = false)
    var id: UUID? = null,

    @ManyToOne(optional = false)
    @JoinColumn(name = "expense_id")
    var expense: Expense,

    @Column(nullable = false)
    var userId: UUID,

    @Column(nullable = false, precision = 12, scale = 2)
    var amount: BigDecimal

)
