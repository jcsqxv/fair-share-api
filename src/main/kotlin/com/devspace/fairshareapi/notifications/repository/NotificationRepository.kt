package com.devspace.fairshareapi.notifications.repository

import com.devspace.fairshareapi.notifications.domain.Notification
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant
import java.util.UUID

interface NotificationRepository : JpaRepository<Notification, UUID> {
    /**
     * The person's notifications, newest first; a null [read], [groupId] or [pattern] (see `SearchPattern`) does not
     * filter. The search sees the text as people do: with the current name in place of [actor].
     */
    @Query(
        """
        SELECT n FROM Notification n
        WHERE n.userId = :userId
          AND (:read IS NULL OR n.read = :read)
          AND (:groupId IS NULL OR n.groupId = :groupId)
          AND (CAST(:pattern AS string) IS NULL
              OR LOWER(REPLACE(n.title, :actor, COALESCE((SELECT u.displayName FROM User u WHERE u.id = n.actorId), :unknownActor))) LIKE LOWER(CAST(:pattern AS string)) ESCAPE '\'
              OR LOWER(REPLACE(n.body, :actor, COALESCE((SELECT u.displayName FROM User u WHERE u.id = n.actorId), :unknownActor))) LIKE LOWER(CAST(:pattern AS string)) ESCAPE '\')
        ORDER BY n.createdAt DESC, n.id DESC
        """,
        countQuery = """
        SELECT COUNT(n) FROM Notification n
        WHERE n.userId = :userId
          AND (:read IS NULL OR n.read = :read)
          AND (:groupId IS NULL OR n.groupId = :groupId)
          AND (CAST(:pattern AS string) IS NULL
              OR LOWER(REPLACE(n.title, :actor, COALESCE((SELECT u.displayName FROM User u WHERE u.id = n.actorId), :unknownActor))) LIKE LOWER(CAST(:pattern AS string)) ESCAPE '\'
              OR LOWER(REPLACE(n.body, :actor, COALESCE((SELECT u.displayName FROM User u WHERE u.id = n.actorId), :unknownActor))) LIKE LOWER(CAST(:pattern AS string)) ESCAPE '\')
        """,
    )
    fun findForUser(
        @Param("userId") userId: UUID,
        @Param("read") read: Boolean?,
        @Param("groupId") groupId: UUID?,
        @Param("pattern") pattern: String?,
        @Param("actor") actor: String,
        @Param("unknownActor") unknownActor: String,
        pageable: Pageable,
    ): Page<Notification>

    fun findByIdAndUserId(
        id: UUID,
        userId: UUID,
    ): Notification?

    fun countByUserIdAndReadFalse(userId: UUID): Long

    /** Marks the person's unread notifications read at [now], in one group when [groupId] is given. */
    @Modifying
    @Query(
        """
        UPDATE Notification n SET n.read = true, n.readAt = :now
        WHERE n.userId = :userId AND n.read = false
          AND (:groupId IS NULL OR n.groupId = :groupId)
        """,
    )
    fun markAllRead(
        @Param("userId") userId: UUID,
        @Param("groupId") groupId: UUID?,
        @Param("now") now: Instant,
    ): Int
}
