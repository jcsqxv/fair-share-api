package com.devspace.fairshareapi.todo.repository

import com.devspace.fairshareapi.shared.storage.ImageUrls
import com.devspace.fairshareapi.todo.dto.ToDoDTO
import com.devspace.fairshareapi.todo.dto.ToDoType
import com.devspace.fairshareapi.users.dto.UserSummaryDTO
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.time.Instant
import java.time.OffsetDateTime
import java.util.UUID

/** A disputed payment by the caller, with what is pending, to tell whether they can still pay its recipient. */
data class DisputedPayment(
    val entry: ToDoDTO,
    val pendingFromPayer: Long,
    val pendingToRecipient: Long,
)

/**
 * What waits for a person in the active groups they are in now. Native SQL, because it reads settlements,
 * join requests, groups and people at once.
 */
@Repository
class ToDoQueries(
    private val jdbcTemplate: NamedParameterJdbcTemplate,
    private val imageUrls: ImageUrls,
) {
    /** Payments [userId] should check, and requests to join groups they are an admin of: the newest [limit]. */
    fun findToAnswer(
        userId: UUID,
        limit: Int,
    ): List<ToDoDTO> = jdbcTemplate.query(TO_ANSWER_SQL, mapOf("userId" to userId, "limit" to limit)) { rs, _ -> entry(rs) }

    /**
     * Payments by [userId] that were disputed and not followed by another one to the same person. One they
     * cancelled doesn't count as another. At most one per group and recipient, newest first.
     */
    fun findDisputed(userId: UUID): List<DisputedPayment> =
        jdbcTemplate.query(DISPUTED_SQL, mapOf("userId" to userId)) { rs, _ ->
            DisputedPayment(entry(rs), rs.getLong("pending_from_payer"), rs.getLong("pending_to_recipient"))
        }

    private fun entry(rs: ResultSet) =
        ToDoDTO(
            type = ToDoType.valueOf(rs.getString("type")),
            groupId = rs.getObject("group_id", UUID::class.java),
            groupName = rs.getString("group_name"),
            person =
                UserSummaryDTO(
                    id = rs.getObject("person_id", UUID::class.java),
                    displayName = rs.getString("display_name"),
                    avatarUrl = imageUrls.avatar(rs.getString("avatar_key"), rs.getString("provider_avatar_url")),
                ),
            amount = rs.getLong("amount").takeUnless { rs.wasNull() },
            currency = rs.getString("currency"),
            resourceId = rs.getObject("resource_id", UUID::class.java),
            happenedAt = instant(rs),
        )

    private fun instant(rs: ResultSet): Instant = rs.getObject("happened_at", OffsetDateTime::class.java).toInstant()

    private companion object {
        const val MY_ACTIVE_GROUPS =
            """
            JOIN groups g ON g.id = w.group_id AND g.status = 'ACTIVE'
            JOIN group_members m ON m.group_id = g.id AND m.user_id = :userId AND m.status = 'ACTIVE'
            """

        const val PERSON = "p.id AS person_id, p.display_name, p.avatar_key, p.provider_avatar_url"

        const val TO_ANSWER_SQL =
            """
            SELECT 'SETTLEMENT_TO_CONFIRM' AS type, w.id AS resource_id, w.created_at AS happened_at, w.amount,
                   g.id AS group_id, g.name AS group_name, g.currency, $PERSON
            FROM settlements w $MY_ACTIVE_GROUPS JOIN users p ON p.id = w.payer_id
            WHERE w.recipient_id = :userId AND w.status = 'PENDING'
            UNION ALL
            SELECT 'JOIN_REQUEST', w.id, w.created_at, NULL, g.id, g.name, NULL, $PERSON
            FROM group_join_requests w $MY_ACTIVE_GROUPS JOIN users p ON p.id = w.user_id
            WHERE m.role = 'ADMIN' AND w.status = 'PENDING'
            ORDER BY happened_at DESC, resource_id DESC
            LIMIT :limit
            """

        const val DISPUTED_SQL =
            """
            SELECT 'SETTLEMENT_DISPUTED' AS type, w.id AS resource_id, w.resolved_at AS happened_at, w.amount,
                   g.id AS group_id, g.name AS group_name, g.currency, $PERSON,
                   (SELECT COALESCE(SUM(o.amount), 0) FROM settlements o
                    WHERE o.group_id = g.id AND o.payer_id = :userId AND o.status = 'PENDING') AS pending_from_payer,
                   (SELECT COALESCE(SUM(o.amount), 0) FROM settlements o
                    WHERE o.group_id = g.id AND o.recipient_id = p.id AND o.status = 'PENDING') AS pending_to_recipient
            FROM settlements w $MY_ACTIVE_GROUPS JOIN users p ON p.id = w.recipient_id
            WHERE w.payer_id = :userId AND w.status = 'DISPUTED'
              AND NOT EXISTS (SELECT 1 FROM settlements later
                              WHERE later.group_id = w.group_id AND later.payer_id = w.payer_id
                                AND later.recipient_id = w.recipient_id AND later.status <> 'CANCELLED'
                                AND later.created_at > w.created_at)
            ORDER BY happened_at DESC, resource_id DESC
            """
    }
}
