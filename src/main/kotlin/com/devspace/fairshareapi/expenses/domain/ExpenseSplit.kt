package com.devspace.fairshareapi.expenses.domain

import com.devspace.fairshareapi.shared.UUIDv7
import com.devspace.fairshareapi.users.domain.User
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.FetchType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.Table
import org.hibernate.annotations.SQLRestriction
import java.util.UUID

@Entity
@Table(name = "expense_splits")
@SQLRestriction("deleted_at IS NULL")
class ExpenseSplit(
    @Id
    @Column(nullable = false, updatable = false)
    val id: UUID = UUIDv7.randomUUID(),
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "expense_id", nullable = false, updatable = false)
    val expense: Expense,
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, updatable = false)
    val user: User,
    @Column(nullable = false)
    var amount: Long,
)
