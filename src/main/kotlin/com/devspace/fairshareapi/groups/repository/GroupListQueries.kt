package com.devspace.fairshareapi.groups.repository

import com.devspace.fairshareapi.groups.domain.GroupStatus
import com.devspace.fairshareapi.groups.dto.GroupSummaryDTO
import com.devspace.fairshareapi.shared.storage.ImageUrls
import com.devspace.fairshareapi.users.dto.UserSummaryDTO
import jakarta.persistence.EntityManager
import jakarta.persistence.Tuple
import org.springframework.stereotype.Repository
import java.sql.Timestamp
import java.time.Instant
import java.time.OffsetDateTime
import java.util.UUID

/** A group in the caller's list, before their balance and the link to its creator's picture are added. */
data class GroupListRow(
    val id: UUID,
    val name: String,
    val description: String?,
    val currency: String,
    val status: GroupStatus,
    val activeMembers: Long,
    val createdBy: Creator,
    val createdAt: Instant,
    val lastActivityAt: Instant,
) {
    data class Creator(
        val id: UUID,
        val displayName: String,
        val avatarKey: String?,
        val providerAvatarUrl: String?,
    )

    fun toDTO(
        yourBalance: Long,
        imageUrls: ImageUrls,
    ) = GroupSummaryDTO(
        id = id,
        name = name,
        description = description,
        currency = currency,
        status = status,
        activeMembers = activeMembers,
        yourBalance = yourBalance,
        createdBy =
            UserSummaryDTO(
                id = createdBy.id,
                displayName = createdBy.displayName,
                avatarUrl = imageUrls.avatar(createdBy.avatarKey, createdBy.providerAvatarUrl),
            ),
        createdAt = createdAt,
        lastActivityAt = lastActivityAt,
    )
}

/**
 * The caller's group list. Native SQL, because the order is computed: a group's last activity is
 * the latest change to the group itself, any expense (deleting one included), any settlement or a member
 * joining. Run through the [EntityManager] so the queries are counted with the rest of the request's.
 */
@Repository
class GroupListQueries(
    private val entityManager: EntityManager,
) {
    fun findPage(
        userId: UUID,
        limit: Int,
        offset: Long,
    ): List<GroupListRow> =
        entityManager
            .createNativeQuery(PAGE_SQL, Tuple::class.java)
            .setParameter("userId", userId)
            .setParameter("limit", limit)
            .setParameter("offset", offset)
            .resultList
            .map { it as Tuple }
            .map {
                GroupListRow(
                    id = it.get("id", UUID::class.java),
                    name = it.get("name", String::class.java),
                    description = it.get("description") as String?,
                    currency = it.get("currency", String::class.java),
                    status = GroupStatus.valueOf(it.get("status", String::class.java)),
                    activeMembers = (it.get("active_members") as Number).toLong(),
                    createdBy =
                        GroupListRow.Creator(
                            id = it.get("creator_id", UUID::class.java),
                            displayName = it.get("creator_name", String::class.java),
                            avatarKey = it.get("creator_avatar_key") as String?,
                            providerAvatarUrl = it.get("creator_provider_avatar_url") as String?,
                        ),
                    createdAt = instant(it.get("created_at")),
                    lastActivityAt = instant(it.get("last_activity_at")),
                )
            }

    fun countForUser(userId: UUID): Long =
        (
            entityManager
                .createNativeQuery(COUNT_SQL)
                .setParameter("userId", userId)
                .singleResult as Number
        ).toLong()

    private fun instant(value: Any?): Instant =
        when (value) {
            is Instant -> value
            is OffsetDateTime -> value.toInstant()
            is Timestamp -> value.toInstant()
            else -> error("Unexpected timestamp type: ${value?.javaClass}")
        }

    private companion object {
        val PAGE_SQL =
            """
            SELECT g.id, g.name, g.description, g.currency, g.status, g.created_at,
                   c.id AS creator_id, c.display_name AS creator_name, c.avatar_key AS creator_avatar_key,
                   c.provider_avatar_url AS creator_provider_avatar_url,
                   (SELECT COUNT(*) FROM group_members am WHERE am.group_id = g.id AND am.status = 'ACTIVE') AS active_members,
                   GREATEST(
                       g.updated_at,
                       (SELECT MAX(e.updated_at) FROM expenses e WHERE e.group_id = g.id),
                       (SELECT MAX(GREATEST(s.created_at, s.resolved_at)) FROM settlements s WHERE s.group_id = g.id),
                       (SELECT MAX(gm.joined_at) FROM group_members gm WHERE gm.group_id = g.id)
                   ) AS last_activity_at
            FROM groups g
            JOIN group_members m ON m.group_id = g.id
            JOIN users c ON c.id = g.created_by
            WHERE m.user_id = :userId AND m.status = 'ACTIVE'
            ORDER BY last_activity_at DESC, g.id DESC
            LIMIT :limit OFFSET :offset
            """.trimIndent()

        val COUNT_SQL =
            "SELECT COUNT(*) FROM group_members m WHERE m.user_id = :userId AND m.status = 'ACTIVE'"
    }
}
