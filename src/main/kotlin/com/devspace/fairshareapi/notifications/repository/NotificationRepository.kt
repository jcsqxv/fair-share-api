package com.devspace.fairshareapi.notifications.repository

import com.devspace.fairshareapi.notifications.domain.Notification
import com.devspace.fairshareapi.notifications.domain.NotificationType
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant
import java.util.UUID

private const val ACTOR_NAME = "COALESCE((SELECT u.displayName FROM User u WHERE u.id = n.actorId), :unknownActor)"
private const val OTHER_ACTOR_NAME = "COALESCE((SELECT u.displayName FROM User u WHERE u.id = n.otherActorId), :unknownActor)"
private const val SHOWN_TITLE = "REPLACE(REPLACE(n.title, :actor, $ACTOR_NAME), :otherActor, $OTHER_ACTOR_NAME)"
private const val SHOWN_BODY = "REPLACE(REPLACE(n.body, :actor, $ACTOR_NAME), :otherActor, $OTHER_ACTOR_NAME)"

private const val FOR_USER = """
    WHERE n.userId = :userId
      AND (:read IS NULL OR n.read = :read)
      AND (:groupId IS NULL OR n.groupId = :groupId)
      AND (CAST(:pattern AS string) IS NULL
          OR LOWER($SHOWN_TITLE) LIKE LOWER(CAST(:pattern AS string)) ESCAPE '\'
          OR LOWER($SHOWN_BODY) LIKE LOWER(CAST(:pattern AS string)) ESCAPE '\')
"""

interface NotificationRepository : JpaRepository<Notification, UUID> {
    /**
     * The person's notifications, newest first; a null [read], [groupId] or [pattern] (see `SearchPattern`) does not
     * filter. The search sees the text as people do: with the current names in place of [actor] and [otherActor].
     */
    @Query(
        "SELECT n FROM Notification n $FOR_USER ORDER BY n.createdAt DESC, n.id DESC",
        countQuery = "SELECT COUNT(n) FROM Notification n $FOR_USER",
    )
    fun findForUser(
        @Param("userId") userId: UUID,
        @Param("read") read: Boolean?,
        @Param("groupId") groupId: UUID?,
        @Param("pattern") pattern: String?,
        @Param("actor") actor: String,
        @Param("otherActor") otherActor: String,
        @Param("unknownActor") unknownActor: String,
        pageable: Pageable,
    ): Page<Notification>

    fun findByIdAndUserId(
        id: UUID,
        userId: UUID,
    ): Notification?

    fun countByUserIdAndReadFalse(userId: UUID): Long

    /**
     * Marks one read at [now], but only while its time is still [seenAt], as it was read before: another comment gives an
     * unread notification a new time, and then it stays unread. 0 when nothing was marked.
     */
    @Modifying(clearAutomatically = true)
    @Query("UPDATE Notification n SET n.read = true, n.readAt = :now WHERE n.id = :id AND n.read = false AND n.createdAt = :seenAt")
    fun markRead(
        @Param("id") id: UUID,
        @Param("seenAt") seenAt: Instant,
        @Param("now") now: Instant,
    ): Int

    /**
     * Marks the person's unread notifications read at [now]; a null [groupId], [resourceId] or [types] (their names)
     * does not filter. As in [markRead], one that another comment changes at the same moment stays unread: when this has to wait for that change, the
     * database looks at the changed row again, but compares it with the time read here before.
     */
    @Modifying
    @Query(
        value = """
        UPDATE notifications n SET read = true, read_at = :now
        FROM (SELECT id, created_at FROM notifications
              WHERE user_id = :userId AND NOT read
                AND (CAST(:groupId AS uuid) IS NULL OR group_id = :groupId)
                AND (CAST(:resourceId AS uuid) IS NULL OR resource_id = :resourceId)
                AND (CAST(:types AS text[]) IS NULL OR type = ANY(CAST(:types AS text[])))) seen
        WHERE n.id = seen.id AND NOT n.read AND n.created_at = seen.created_at
        """,
        nativeQuery = true,
    )
    fun markAllRead(
        @Param("userId") userId: UUID,
        @Param("groupId") groupId: UUID?,
        @Param("resourceId") resourceId: UUID?,
        @Param("types") types: Array<String>?,
        @Param("now") now: Instant,
    ): Int

    /** Marks everyone's unread notifications of this [type] about [resourceId] read at [now]. */
    @Modifying
    @Query(
        """
        UPDATE Notification n SET n.read = true, n.readAt = :now
        WHERE n.resourceId = :resourceId AND n.type = :type AND n.read = false
        """,
    )
    fun markReadForEveryone(
        @Param("type") type: NotificationType,
        @Param("resourceId") resourceId: UUID,
        @Param("now") now: Instant,
    ): Int
}
