package com.devspace.fairshareapi.notifications.domain

/**
 * The kinds of notification, each with its channels: [inApp] saves a notification to read in
 * the app, [email] queues an email. Callers can't choose, so a kind is always sent the same way.
 */
enum class NotificationType(
    val inApp: Boolean = true,
    val email: Boolean = true,
) {
    // Too common to email about
    MEMBER_JOINED(email = false),
    MEMBER_LEFT,

    // The person can no longer open the group
    MEMBER_REMOVED(inApp = false),

    // Too common to email about
    EXPENSE_ADDED(email = false),
    EXPENSE_EDITED(email = false),
    EXPENSE_DELETED(email = false),
    EXPENSE_RESTORED(email = false),

    EXPENSE_OBJECTED,
    EXPENSE_OBJECTION_ANSWERED,
    EXPENSE_OBJECTION_INSISTED,
    EXPENSE_OBJECTION_ENDED,

    // Too common to email about. While it is unread, it gathers the later comments on the same expense or payment
    COMMENT_ADDED(email = false),

    SETTLEMENT_INITIATED,
    SETTLEMENT_PROOF_SENT,
    SETTLEMENT_CONFIRMED,
    SETTLEMENT_DISPUTED,
    SETTLEMENT_CANCELLED,
    BALANCE_REMINDER,
    GROUP_ARCHIVED,
    GROUP_REACTIVATED,
    RECURRING_EXPENSE_PAUSED,

    // Join approval: admins hear of each request; the requester, not yet a member, by email only
    JOIN_REQUESTED,
    JOIN_APPROVED(inApp = false),
    JOIN_REJECTED(inApp = false),

    // About the person's own account, in case it wasn't them. Always sent, see EmailCategory
    PAYMENT_DETAILS_CHANGED(inApp = false),
    EMAIL_CHANGED(inApp = false),
}
