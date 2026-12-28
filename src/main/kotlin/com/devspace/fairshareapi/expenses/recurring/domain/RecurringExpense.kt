package com.devspace.fairshareapi.expenses.recurring.domain

import com.devspace.fairshareapi.expenses.domain.SplitType
import com.devspace.fairshareapi.shared.domain.BaseEntity
import jakarta.persistence.CollectionTable
import jakarta.persistence.Column
import jakarta.persistence.ElementCollection
import jakarta.persistence.Embeddable
import jakarta.persistence.Entity
import jakarta.persistence.EntityListeners
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.JoinColumn
import jakarta.persistence.OrderColumn
import jakarta.persistence.Table
import org.hibernate.annotations.BatchSize
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import org.springframework.data.annotation.CreatedDate
import org.springframework.data.annotation.LastModifiedDate
import org.springframework.data.jpa.domain.support.AuditingEntityListener
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

enum class Frequency {
    /** Every 7 days, on the start date's weekday. */
    WEEKLY,

    /** Every month, on a day from 1 to 28, which every month has. */
    MONTHLY,
}

enum class RecurringExpenseStatus {
    ACTIVE,
    PAUSED,

    /** Final: it creates nothing more, and is kept because its expenses link to it. */
    ENDED,
}

/** A payer or a participant of a recurring expense, with an amount where an expense would need one. */
@Embeddable
class RecurringExpensePart(
    @Column(name = "user_id", nullable = false)
    var userId: UUID,
    @Column(name = "amount")
    var amount: Long?,
)

/**
 * A template for an expense that repeats, such as rent. Its fields are an expense's, in the
 * template's own [currency], without a date; a daily job creates one expense on each due date.
 */
@Entity
@Table(name = "recurring_expenses")
@EntityListeners(AuditingEntityListener::class)
class RecurringExpense(
    @Column(name = "group_id", nullable = false, updatable = false)
    val groupId: UUID,
    @Column(name = "created_by", nullable = false, updatable = false)
    val createdById: UUID,
    @Column(nullable = false, length = 120)
    var title: String,
    @Column(nullable = false)
    var amount: Long,
    @Column(nullable = false, length = 3)
    var currency: String,
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    var splitType: SplitType,
    @Column(nullable = false)
    var eachPaidOwnShare: Boolean,
    @Column(length = 50)
    var category: String?,
    @Column(columnDefinition = "TEXT")
    var notes: String?,
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var frequency: Frequency,
    var dayOfMonth: Int?,
    @Column(nullable = false)
    var startDate: LocalDate,
    var endDate: LocalDate?,
    // Only an active template has one
    var nextDueDate: LocalDate?,
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var status: RecurringExpenseStatus = RecurringExpenseStatus.ACTIVE,
    @Column(length = 500)
    var pausedReason: String? = null,
    /** Who had left the group when the job paused it; its reason is written from their current names. */
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(columnDefinition = "uuid[]")
    var pausedMemberIds: List<UUID>? = null,
    @ElementCollection
    @CollectionTable(name = "recurring_expense_payers", joinColumns = [JoinColumn(name = "recurring_expense_id")])
    @OrderColumn(name = "position")
    @BatchSize(size = 100)
    var payers: MutableList<RecurringExpensePart> = mutableListOf(),
    @ElementCollection
    @CollectionTable(name = "recurring_expense_splits", joinColumns = [JoinColumn(name = "recurring_expense_id")])
    @OrderColumn(name = "position")
    @BatchSize(size = 100)
    var splits: MutableList<RecurringExpensePart> = mutableListOf(),
    @CreatedDate
    @Column(nullable = false, updatable = false)
    var createdAt: Instant = Instant.now(),
    @LastModifiedDate
    @Column(nullable = false)
    var updatedAt: Instant = Instant.now(),
    // Written only by the repository's countUp, which compares and counts in one statement
    @Column(nullable = false, updatable = false)
    var version: Long = 1,
) : BaseEntity()
