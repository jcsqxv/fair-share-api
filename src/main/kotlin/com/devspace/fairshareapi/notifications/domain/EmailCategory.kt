package com.devspace.fairshareapi.notifications.domain

import com.devspace.fairshareapi.users.domain.User

/** The kinds of email a person can turn off, each with its own setting. */
enum class EmailCategory {
    ACTIVITY,
    REMINDERS,
    ;

    fun isWantedBy(user: User): Boolean =
        when (this) {
            ACTIVITY -> user.activityEmails
            REMINDERS -> user.reminderEmails
        }

    companion object {
        /** Null for emails about the security of the account, which can't be turned off. */
        fun of(type: NotificationType): EmailCategory? =
            when (type) {
                NotificationType.PAYMENT_DETAILS_CHANGED, NotificationType.EMAIL_CHANGED -> null
                NotificationType.BALANCE_REMINDER -> REMINDERS
                else -> ACTIVITY
            }
    }
}
