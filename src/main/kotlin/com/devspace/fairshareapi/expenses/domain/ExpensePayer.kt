package com.devspace.fairshareapi.expenses.domain

import com.devspace.fairshareapi.shared.domain.BaseEntity
import com.devspace.fairshareapi.users.domain.User
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.FetchType
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.Table

/**
 * What one person paid towards an expense (FS-066): [originalAmount] in the expense's own currency and
 * [amount] in the group's. An expense's payers always add up to its total.
 */
@Entity
@Table(name = "expense_payers")
class ExpensePayer(
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "expense_id", nullable = false, updatable = false)
    val expense: Expense,
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, updatable = false)
    val user: User,
    @Column(nullable = false)
    var amount: Long,
    @Column(nullable = false)
    var originalAmount: Long,
) : BaseEntity()
