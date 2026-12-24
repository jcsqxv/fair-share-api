package com.devspace.fairshareapi.notifications.domain

import com.devspace.fairshareapi.users.domain.User

/** The kinds of email a person can turn off (FS-041), each with its own setting. */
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
        fun of(type: NotificationType): EmailCategory = if (type == NotificationType.BALANCE_REMINDER) REMINDERS else ACTIVITY
    }
}
