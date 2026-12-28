package com.devspace.fairshareapi.groups.domain

enum class InviteCodeDuration(
    val hours: Long,
) {
    SIX_HOURS(6),
    ONE_DAY(24),
    SEVEN_DAYS(168),
    THIRTY_DAYS(720),
}
