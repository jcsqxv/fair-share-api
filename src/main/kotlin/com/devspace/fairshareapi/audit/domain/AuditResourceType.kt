package com.devspace.fairshareapi.audit.domain

/** What an entry is about. Entries of the [adminsOnly] kinds are never shown to other members, nor counted for them. */
enum class AuditResourceType(
    val adminsOnly: Boolean,
) {
    EXPENSE(adminsOnly = false),
    RECURRING_EXPENSE(adminsOnly = false),
    SETTLEMENT(adminsOnly = false),
    GROUP(adminsOnly = false),
    MEMBER(adminsOnly = false),
    INVITE(adminsOnly = true),
    JOIN_REQUEST(adminsOnly = true),
    USER(adminsOnly = true),
}
