package com.devspace.fairshareapi.expenses.domain

import com.devspace.fairshareapi.shared.domain.BaseEntity
import com.devspace.fairshareapi.users.domain.User
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.FetchType
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.Table
import org.hibernate.annotations.SQLRestriction
import java.math.BigDecimal
import java.time.Instant

@Entity
@Table(name = "expense_splits")
@SQLRestriction("deleted_at IS NULL")
class ExpenseSplit(
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "expense_id", nullable = false, updatable = false)
    val expense: Expense,
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, updatable = false)
    val user: User,
    @Column(nullable = false)
    var amount: Long,
    @Column(nullable = false, length = 3)
    var targetCurrency: String,
    @Column(nullable = false, precision = 24, scale = 10)
    var exchangeRate: BigDecimal,
    // The share in the expense's original currency; [amount] is in the group's
    @Column(nullable = false)
    var originalAmount: Long = amount,
    // How much of [amount] is on hold because of an objection, and so in no balance; ExpenseHoldService works it out
    @Column(nullable = false)
    var onHold: Long = 0,
    // When the expense last changed for this person; null while it is as it was added
    val changedAt: Instant? = null,
) : BaseEntity()
