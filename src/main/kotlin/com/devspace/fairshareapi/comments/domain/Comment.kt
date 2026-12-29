package com.devspace.fairshareapi.comments.domain

import com.devspace.fairshareapi.notifications.domain.ResourceType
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
import java.util.UUID

/** What can be commented on. */
enum class CommentedOn(
    val resourceType: ResourceType,
) {
    EXPENSE(ResourceType.EXPENSE),
    SETTLEMENT(ResourceType.SETTLEMENT),
}

@Schema(description = "`BY_AUTHOR`: its author deleted it. `BY_ADMIN`: an admin of the group removed it.")
enum class CommentDeletion { BY_AUTHOR, BY_ADMIN }

/**
 * What [author] said about an expense or a payment: exactly one of [expenseId] and [settlementId] is set. It never
 * changes, except that it can be deleted, which only the repository does: its text goes and the rest stays as a trace.
 */
@Entity
@Table(name = "comments")
class Comment(
    @Column(updatable = false)
    val expenseId: UUID?,
    @Column(updatable = false)
    val settlementId: UUID?,
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "author_id", nullable = false, updatable = false)
    val author: User,
    @Column(updatable = false, length = 500)
    val text: String?,
    @Column(nullable = false, updatable = false)
    val createdAt: Instant,
    @Enumerated(EnumType.STRING)
    @Column(updatable = false, length = 20)
    val deletion: CommentDeletion? = null,
) : BaseEntity()
