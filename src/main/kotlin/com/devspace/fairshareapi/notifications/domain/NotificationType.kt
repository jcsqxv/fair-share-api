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
    EXPENSE_ADDED,
    EXPENSE_EDITED,
    EXPENSE_DELETED,
    EXPENSE_RESTORED,
    SETTLEMENT_INITIATED,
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
}
