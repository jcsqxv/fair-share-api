package com.devspace.fairshareapi.groups.repository

import com.devspace.fairshareapi.groups.domain.GroupStatus
import com.devspace.fairshareapi.groups.dto.GroupSummaryDTO
import com.devspace.fairshareapi.shared.SearchPattern
import com.devspace.fairshareapi.shared.storage.ImageUrls
import com.devspace.fairshareapi.users.dto.UserSummaryDTO
import jakarta.persistence.EntityManager
import jakarta.persistence.Query
import jakarta.persistence.Tuple
import org.springframework.data.domain.Pageable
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

/** Which of [userId]'s groups to list: all of them, or those matching [pattern] (see [SearchPattern]) and [status]. */
data class GroupSearch(
    val userId: UUID,
    val pattern: String? = null,
    val status: GroupStatus? = null,
)

/**
 * The caller's group list. Native SQL, because the order is computed: a group's last activity is
 * the latest change to the group itself, any expense (deleting one included), any settlement or a member
 * joining. Run through the [EntityManager] so the queries are counted with the rest of the request's.
 */
@Repository
class GroupListQueries(
    private val entityManager: EntityManager,
) {
    /**
     * One page of the groups, ordered by [page]'s sort, whose properties must be values of [SORTS]: they are written
     * into the SQL. With [among], which can't be empty, only those groups.
     */
    fun findPage(
        search: GroupSearch,
        page: Pageable,
        among: Collection<UUID>? = null,
    ): List<GroupListRow> {
        val onlyAmong = if (among == null) "" else "AND g.id IN (:among)"
        val order = page.sort.joinToString { "${it.property} ${it.direction}" }
        return entityManager
            .createNativeQuery("$PAGE_SQL ${where(search)} $onlyAmong ORDER BY $order LIMIT :limit OFFSET :offset", Tuple::class.java)
            .bind(search)
            .apply { if (among != null) setParameter("among", among) }
            .setParameter("limit", page.pageSize)
            .setParameter("offset", page.offset)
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
    }

    fun findIds(search: GroupSearch): List<UUID> =
        entityManager
            .createNativeQuery("SELECT g.id $FROM_SQL ${where(search)}", UUID::class.java)
            .bind(search)
            .resultList
            .map { it as UUID }

    fun count(search: GroupSearch): Long =
        (
            entityManager
                .createNativeQuery("SELECT COUNT(*) $FROM_SQL ${where(search)}")
                .bind(search)
                .singleResult as Number
        ).toLong()

    private fun where(search: GroupSearch): String =
        listOfNotNull(
            "WHERE m.user_id = :userId AND m.status = 'ACTIVE'",
            search.pattern?.let { SEARCH_SQL },
            search.status?.let { "AND g.status = :status" },
        ).joinToString(" ")

    private fun Query.bind(search: GroupSearch): Query {
        setParameter("userId", search.userId)
        search.pattern?.let { setParameter("pattern", it) }
        search.status?.let { setParameter("status", it.name) }
        return this
    }

    private fun instant(value: Any?): Instant =
        when (value) {
            is Instant -> value
            is OffsetDateTime -> value.toInstant()
            is Timestamp -> value.toInstant()
            else -> error("Unexpected timestamp type: ${value?.javaClass}")
        }

    companion object {
        /** What the list can be sorted by, each with its SQL. */
        val SORTS = mapOf("lastActivityAt" to "last_activity_at", "name" to "lower(g.name)")
        const val TIEBREAKER = "g.id"

        private const val FROM_SQL = "FROM groups g JOIN group_members m ON m.group_id = g.id"

        // The caller is in every group listed, so their own name would match them all
        private val SEARCH_SQL =
            """
            AND (lower(g.name) LIKE lower(:pattern)
                OR lower(g.description) LIKE lower(:pattern)
                OR EXISTS (SELECT 1 FROM group_members sm JOIN users su ON su.id = sm.user_id
                           WHERE sm.group_id = g.id AND sm.status = 'ACTIVE' AND sm.user_id <> :userId
                             AND lower(su.display_name) LIKE lower(:pattern)))
            """.trimIndent()

        private val PAGE_SQL =
            """
            SELECT g.id, g.name, g.description, g.currency, g.status, g.created_at,
                   c.id AS creator_id, c.display_name AS creator_name, c.avatar_key AS creator_avatar_key,
                   c.provider_avatar_url AS creator_provider_avatar_url,
                   (SELECT COUNT(*) FROM group_members am WHERE am.group_id = g.id AND am.status = 'ACTIVE') AS active_members,
                   GREATEST(
                       g.updated_at,
                       (SELECT MAX(e.updated_at) FROM expenses e WHERE e.group_id = g.id),
                       (SELECT MAX(GREATEST(s.created_at, s.proof_sent_at, s.resolved_at)) FROM settlements s WHERE s.group_id = g.id),
                       (SELECT MAX(gm.joined_at) FROM group_members gm WHERE gm.group_id = g.id)
                   ) AS last_activity_at
            $FROM_SQL
            JOIN users c ON c.id = g.created_by
            """.trimIndent()
    }
}
