package com.devspace.fairshareapi.expenses.objections.domain

import com.devspace.fairshareapi.expenses.domain.Expense
import com.devspace.fairshareapi.shared.domain.BaseEntity
import com.devspace.fairshareapi.users.domain.User
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.FetchType
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.Table
import java.time.Instant

/** What ended an objection: the person said the expense is right after all, or it changed for them. */
enum class ObjectionEnd { ACCEPTED, EXPENSE_CHANGED }

@Schema(
    description =
        "`OPEN`: not answered yet. `ANSWERED`: answered, and the person who objected hasn't replied. `INSISTED`: they say it " +
            "still isn't right. These three keep it on hold. `ACCEPTED`: they said it is right after all. " +
            "`EXPENSE_CHANGED`: an edit changed the expense for them, which ended the objection.",
)
enum class ObjectionStatus { OPEN, ANSWERED, INSISTED, ACCEPTED, EXPENSE_CHANGED }

/** [user], who shares in the expense or paid towards it, says that it isn't right. It holds until it ends. */
@Entity
@Table(name = "expense_objections")
class ExpenseObjection(
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "expense_id", nullable = false, updatable = false)
    val expense: Expense,
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, updatable = false)
    val user: User,
    @Column(nullable = false, updatable = false, length = 500)
    val reason: String,
    @Column(nullable = false, updatable = false)
    val createdAt: Instant,
) : BaseEntity() {
    @Column(length = 500)
    var answer: String? = null
        protected set

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "answered_by")
    var answeredBy: User? = null
        protected set

    var answeredAt: Instant? = null
        protected set

    var insistedAt: Instant? = null
        protected set

    var endedAt: Instant? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    var endReason: ObjectionEnd? = null
        protected set

    val isOpen: Boolean get() = endedAt == null

    val status: ObjectionStatus
        get() =
            when {
                endReason == ObjectionEnd.ACCEPTED -> ObjectionStatus.ACCEPTED
                endReason == ObjectionEnd.EXPENSE_CHANGED -> ObjectionStatus.EXPENSE_CHANGED
                insistedAt != null -> ObjectionStatus.INSISTED
                answeredAt != null -> ObjectionStatus.ANSWERED
                else -> ObjectionStatus.OPEN
            }

    fun answer(
        text: String,
        by: User,
        at: Instant,
    ) {
        check(status == ObjectionStatus.OPEN)
        answer = text
        answeredBy = by
        answeredAt = at
    }

    fun insist(at: Instant) {
        check(status == ObjectionStatus.ANSWERED)
        insistedAt = at
    }

    fun end(
        reason: ObjectionEnd,
        at: Instant,
    ) {
        check(isOpen)
        endReason = reason
        endedAt = at
    }
}
