package com.devspace.fairshareapi.expenses.domain

import com.devspace.fairshareapi.shared.domain.BaseEntity
import com.devspace.fairshareapi.users.domain.User
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.FetchType
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.Table
import java.time.Instant

/** A photo on an expense, such as a receipt or a transfer screenshot. It stays if whoever added it leaves. */
@Entity
@Table(name = "expense_photos")
class ExpensePhoto(
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "expense_id", nullable = false, updatable = false)
    val expense: Expense,
    // The image's storage key; responses show a presigned link, never the key
    @Column(nullable = false, updatable = false, length = 255)
    val photoKey: String,
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "added_by", nullable = false, updatable = false)
    val addedBy: User,
    @Column(nullable = false, updatable = false)
    val addedAt: Instant = Instant.now(),
    // Of the file as it was uploaded, so the same one isn't added twice; null for photos from before this was kept
    @Column(updatable = false, length = 64)
    val sha256: String? = null,
) : BaseEntity()
