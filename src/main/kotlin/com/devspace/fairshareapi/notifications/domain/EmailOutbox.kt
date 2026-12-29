package com.devspace.fairshareapi.notifications.domain

import com.devspace.fairshareapi.shared.domain.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Table
import java.time.Instant
import java.util.UUID

/** SKIPPED: its person turned that kind of email off before it was sent. */
enum class EmailStatus { PENDING, SENT, FAILED, SKIPPED }

/**
 * One email to send, saved with the change it reports. The address is looked up when it is
 * sent, so a changed address is used, unless there is a [recipient].
 */
@Entity
@Table(name = "email_outbox")
class EmailOutbox(
    @Column(nullable = false, updatable = false)
    val userId: UUID,
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 100)
    val notificationType: NotificationType,
    @Column(nullable = false, updatable = false)
    val subject: String,
    @Column(nullable = false, updatable = false, columnDefinition = "TEXT")
    val body: String,
    /** Whose name goes where the subject and body hold [ACTOR][com.devspace.fairshareapi.notifications.service.ACTOR]. */
    @Column(updatable = false)
    val actorId: UUID? = null,
    @Column(updatable = false)
    val groupId: UUID?,
    @Enumerated(EnumType.STRING)
    @Column(updatable = false, length = 50)
    val resourceType: ResourceType?,
    @Column(updatable = false)
    val resourceId: UUID?,
    @Column(updatable = false)
    val recipient: String? = null,
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var status: EmailStatus = EmailStatus.PENDING,
    @Column(nullable = false)
    var attempts: Int = 0,
    @Column(nullable = false)
    var nextAttemptAt: Instant = Instant.now(),
    @Column(length = 500)
    var lastError: String? = null,
    @Column(nullable = false, updatable = false)
    val createdAt: Instant = Instant.now(),
    var sentAt: Instant? = null,
) : BaseEntity()
