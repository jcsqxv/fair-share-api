package com.devspace.fairshareapi.comments.service

import com.devspace.fairshareapi.comments.domain.Comment
import com.devspace.fairshareapi.comments.domain.CommentedOn
import com.devspace.fairshareapi.notifications.domain.ResourceType
import com.devspace.fairshareapi.notifications.service.NotificationTexts
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID

/**
 * Tells people in the app about comments: one unread notification per person and expense or payment, which gathers
 * the comments until it is read. Its text is always written from the comments it gathered that are still there, so
 * a deleted one leaves it too.
 *
 * Native SQL, because the database has to decide in one statement whether there is an unread notification: it may be
 * marked read at the same moment, and then the comment needs a new one.
 */
@Component
class CommentNotices(
    private val jdbcTemplate: NamedParameterJdbcTemplate,
) {
    private class Notice(
        val id: UUID,
        val userId: UUID,
        val read: Boolean,
        val resourceType: ResourceType,
        val resourceId: UUID,
    )

    private class Said(
        val by: UUID,
        val text: String,
        val at: Instant,
    )

    private class Payment(
        val payerId: UUID,
        val recipientId: UUID,
        val amount: Long,
        val currency: String,
    )

    /** Tells [userIds] about a [comment] that was just saved, in the transaction that saved it. */
    @Transactional(propagation = Propagation.MANDATORY)
    fun tell(
        userIds: Collection<UUID>,
        comment: Comment,
        on: CommentedOn,
        onId: UUID,
        groupId: UUID,
    ) {
        if (userIds.isEmpty()) return
        jdbcTemplate.update(
            GATHER_SQL,
            mapOf(
                "userIds" to userIds.toSet(),
                "groupId" to groupId,
                "resourceType" to on.resourceType.name,
                "resourceId" to onId,
                "at" to Timestamp.from(comment.createdAt),
                "commentId" to comment.id,
            ),
        )
        writeAgain(listOf(comment.id))
    }

    /** Takes comments whose text was just deleted out of every notification about them, in the same transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    fun removeDeleted(commentIds: List<UUID>) = commentIds.chunked(BATCH).forEach(::writeAgain)

    /** Writes every notification that gathered one of [commentIds] from what is left of its comments. */
    private fun writeAgain(commentIds: List<UUID>) {
        // Locked first, so the comments read next include any that was being added
        val notices =
            jdbcTemplate.query(LOCK_SQL, mapOf("commentIds" to commentIds)) { rs, _ ->
                Notice(
                    id = rs.getObject("id", UUID::class.java),
                    userId = rs.getObject("user_id", UUID::class.java),
                    read = rs.getBoolean("read"),
                    resourceType = ResourceType.valueOf(rs.getString("resource_type")),
                    resourceId = rs.getObject("resource_id", UUID::class.java),
                )
            }
        notices.chunked(BATCH).forEach(::write)
    }

    private fun write(notices: List<Notice>) {
        val said = findSaid(notices.map { it.id })
        val (left, empty) = notices.partition { it.id in said }

        empty.filter { !it.read }.map { it.id }.ifNotEmpty {
            jdbcTemplate.update("DELETE FROM notifications WHERE id IN (:ids)", mapOf("ids" to it))
        }
        // One that was read stays, but without what was said
        empty.filter { it.read }.map { it.id }.ifNotEmpty {
            jdbcTemplate.update("UPDATE notifications SET body = NULL WHERE id IN (:ids)", mapOf("ids" to it))
        }
        if (left.isEmpty()) return

        val titles = findTitles(left.idsOf(ResourceType.EXPENSE))
        val payments = findPayments(left.idsOf(ResourceType.SETTLEMENT))
        val updates =
            left.map { notice ->
                val comments = said.getValue(notice.id)
                val about =
                    if (notice.resourceType == ResourceType.EXPENSE) {
                        titles.getValue(notice.resourceId)
                    } else {
                        val payment = payments.getValue(notice.resourceId)
                        NotificationTexts.paymentFor(
                            notice.userId,
                            payment.payerId,
                            payment.recipientId,
                            payment.amount,
                            payment.currency,
                        )
                    }
                val newest = comments.first()
                val message = NotificationTexts.commented(comments.map { it.by }.distinct(), about, newest.text).fitted()
                MapSqlParameterSource()
                    .addValue("id", notice.id)
                    .addValue("title", message.title)
                    .addValue("body", message.body)
                    .addValue("actorId", message.actorId)
                    .addValue("otherActorId", message.otherActorId)
                    .addValue("at", Timestamp.from(newest.at))
            }
        jdbcTemplate.batchUpdate(WRITE_SQL, updates.toTypedArray())
    }

    /** The comments each notification gathered that weren't deleted, newest first. */
    private fun findSaid(notificationIds: List<UUID>): Map<UUID, List<Said>> =
        jdbcTemplate
            .query(SAID_SQL, mapOf("ids" to notificationIds)) { rs, _ ->
                rs.getObject("notification_id", UUID::class.java) to
                    Said(rs.getObject("author_id", UUID::class.java), rs.getString("text"), rs.getTimestamp("created_at").toInstant())
            }.groupBy({ it.first }, { it.second })

    private fun findTitles(expenseIds: Set<UUID>): Map<UUID, String> {
        if (expenseIds.isEmpty()) return emptyMap()
        return jdbcTemplate
            .query("SELECT id, title FROM expenses WHERE id IN (:ids)", mapOf("ids" to expenseIds)) { rs, _ ->
                rs.getObject("id", UUID::class.java) to rs.getString("title")
            }.toMap()
    }

    private fun findPayments(settlementIds: Set<UUID>): Map<UUID, Payment> {
        if (settlementIds.isEmpty()) return emptyMap()
        return jdbcTemplate
            .query(PAYMENTS_SQL, mapOf("ids" to settlementIds)) { rs, _ ->
                rs.getObject("id", UUID::class.java) to
                    Payment(
                        payerId = rs.getObject("payer_id", UUID::class.java),
                        recipientId = rs.getObject("recipient_id", UUID::class.java),
                        amount = rs.getLong("amount"),
                        currency = rs.getString("currency"),
                    )
            }.toMap()
    }

    private fun List<Notice>.idsOf(type: ResourceType) = filter { it.resourceType == type }.map { it.resourceId }.toSet()

    private fun List<UUID>.ifNotEmpty(action: (List<UUID>) -> Unit) {
        if (isNotEmpty()) action(this)
    }

    private companion object {
        const val BATCH = 1000

        // The conflict is with the unread one, if there is one; one that is being marked read is waited for. The title
        // is written right after. In the order of the people, as in LOCK_SQL, so two changes never wait for each other.
        const val GATHER_SQL =
            """
            WITH told AS (
                INSERT INTO notifications (id, user_id, group_id, type, title, resource_type, resource_id, read, created_at)
                SELECT gen_random_uuid(), u.id, :groupId, 'COMMENT_ADDED', '', :resourceType, :resourceId, false, :at
                FROM users u WHERE u.id IN (:userIds) ORDER BY u.id
                ON CONFLICT (user_id, resource_type, resource_id) WHERE type = 'COMMENT_ADDED' AND NOT read
                DO UPDATE SET created_at = EXCLUDED.created_at
                RETURNING id
            )
            INSERT INTO comment_notifications (notification_id, comment_id) SELECT id, :commentId FROM told
            """

        const val LOCK_SQL =
            """
            SELECT id, user_id, read, resource_type, resource_id FROM notifications
            WHERE id IN (SELECT notification_id FROM comment_notifications WHERE comment_id IN (:commentIds))
            ORDER BY user_id, id
            FOR UPDATE
            """

        const val SAID_SQL =
            """
            SELECT g.notification_id, c.author_id, c.text, c.created_at
            FROM comment_notifications g JOIN comments c ON c.id = g.comment_id
            WHERE g.notification_id IN (:ids) AND c.deletion IS NULL
            ORDER BY c.created_at DESC, c.id DESC
            """

        const val PAYMENTS_SQL =
            """
            SELECT s.id, s.payer_id, s.recipient_id, s.amount, g.currency
            FROM settlements s JOIN groups g ON g.id = s.group_id
            WHERE s.id IN (:ids)
            """

        const val WRITE_SQL =
            """
            UPDATE notifications
            SET title = :title, body = :body, actor_id = :actorId, other_actor_id = :otherActorId, created_at = :at
            WHERE id = :id
            """
    }
}
