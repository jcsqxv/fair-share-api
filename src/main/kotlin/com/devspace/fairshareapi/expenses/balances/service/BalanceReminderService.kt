package com.devspace.fairshareapi.expenses.balances.service

import com.devspace.fairshareapi.notifications.domain.NotificationType
import com.devspace.fairshareapi.notifications.domain.ResourceType
import com.devspace.fairshareapi.notifications.service.NotificationService
import com.devspace.fairshareapi.notifications.service.NotificationTexts
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.sql.Timestamp
import java.time.Duration
import java.time.Instant
import java.util.UUID

data class ReminderGroup(
    val id: UUID,
    val name: String,
    val currency: String,
)

/**
 * The steps of the weekly balance reminder (FS-049). `group_members.last_balance_reminder_at` is
 * written only here, by SQL: it is not mapped on GroupMember, so saving a member loaded earlier can
 * never put back an older time.
 */
@Service
class BalanceReminderService(
    private val jdbcTemplate: NamedParameterJdbcTemplate,
    private val notificationService: NotificationService,
) {
    /** Up to [limit] active groups with ids after [after], in id order, so groups are read a batch at a time. */
    @Transactional(readOnly = true)
    fun activeGroupsAfter(
        after: UUID,
        limit: Int,
    ): List<ReminderGroup> =
        jdbcTemplate.query(
            "SELECT id, name, currency FROM groups WHERE status = 'ACTIVE' AND id > :after ORDER BY id LIMIT :limit",
            mapOf("after" to after, "limit" to limit),
        ) { rs, _ -> ReminderGroup(rs.getObject("id", UUID::class.java), rs.getString("name"), rs.getString("currency")) }

    /** The group's active members not reminded since [now] less [INTERVAL]. */
    @Transactional(readOnly = true)
    fun dueMembers(
        groupId: UUID,
        now: Instant,
    ): Set<UUID> =
        jdbcTemplate
            .queryForList(
                """
                SELECT user_id FROM group_members
                WHERE group_id = :groupId AND status = 'ACTIVE'
                  AND (last_balance_reminder_at IS NULL OR last_balance_reminder_at <= :cutoff)
                """.trimIndent(),
                mapOf("groupId" to groupId, "cutoff" to Timestamp.from(now.minus(INTERVAL))),
                UUID::class.java,
            ).filterNotNull()
            .toSet()

    /**
     * Reminds one member of their [balance], in its own transaction: a failure undoes only this reminder,
     * and its time, so they are tried again next run. Records the time first, and only if they are still
     * an active member not reminded in the last 7 days, so two runs never remind anyone twice.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun remind(
        group: ReminderGroup,
        userId: UUID,
        balance: Long,
        now: Instant,
    ): Boolean {
        val claimed =
            jdbcTemplate.update(
                """
                UPDATE group_members SET last_balance_reminder_at = :now
                WHERE group_id = :groupId AND user_id = :userId AND status = 'ACTIVE'
                  AND (last_balance_reminder_at IS NULL OR last_balance_reminder_at <= :cutoff)
                """.trimIndent(),
                mapOf(
                    "now" to Timestamp.from(now),
                    "groupId" to group.id,
                    "userId" to userId,
                    "cutoff" to Timestamp.from(now.minus(INTERVAL)),
                ),
            )
        if (claimed == 0) return false

        notificationService.notify(
            userIds = listOf(userId),
            type = NotificationType.BALANCE_REMINDER,
            message = NotificationTexts.balanceReminder(balance, group.currency, group.name),
            groupId = group.id,
            resourceType = ResourceType.GROUP,
            resourceId = group.id,
            email = true,
        )
        return true
    }

    companion object {
        val INTERVAL: Duration = Duration.ofDays(7)
    }
}
