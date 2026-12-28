package com.devspace.fairshareapi.notifications

import com.devspace.fairshareapi.notifications.service.ACTOR
import com.devspace.fairshareapi.notifications.service.UNKNOWN_ACTOR

/**
 * SQL for a stored notification or email text [column] as people see it, with the current name of the
 * person it names in place of [ACTOR], as the app fills it in. For tests that read the tables directly.
 */
fun shown(column: String): String =
    "replace($column, '$ACTOR', coalesce((SELECT u.display_name FROM users u WHERE u.id = actor_id), '$UNKNOWN_ACTOR'))"
