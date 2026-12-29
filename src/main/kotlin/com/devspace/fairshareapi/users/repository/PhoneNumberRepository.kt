package com.devspace.fairshareapi.users.repository

import com.devspace.fairshareapi.users.dto.PhoneNumberGroupDTO
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

/**
 * In which groups each person shows their phone number. Written only here, by SQL: a member loaded earlier and
 * saved for another reason can then never show a number again that was hidden meanwhile.
 */
@Repository
class PhoneNumberRepository(
    private val jdbcTemplate: NamedParameterJdbcTemplate,
) {
    fun hasNumber(userId: UUID): Boolean =
        jdbcTemplate.queryForObject(
            "SELECT count(*) FROM users WHERE id = :userId AND phone_number IS NOT NULL",
            mapOf("userId" to userId),
            Int::class.java,
        ) == 1

    /** False if the person isn't an active member of the group. */
    fun setShown(
        groupId: UUID,
        userId: UUID,
        shown: Boolean,
    ): Boolean =
        jdbcTemplate.update(
            """
            UPDATE group_members SET phone_number_shown = :shown
            WHERE group_id = :groupId AND user_id = :userId AND status = 'ACTIVE'
            """.trimIndent(),
            mapOf("shown" to shown, "groupId" to groupId, "userId" to userId),
        ) == 1

    fun hideEverywhere(userId: UUID) {
        jdbcTemplate.update(
            "UPDATE group_members SET phone_number_shown = false WHERE user_id = :userId AND phone_number_shown",
            mapOf("userId" to userId),
        )
    }

    /** The groups where the person shows it, by name. */
    fun findGroupsShownIn(userId: UUID): List<PhoneNumberGroupDTO> =
        jdbcTemplate.query(
            """
            SELECT g.id, g.name FROM group_members m JOIN groups g ON g.id = m.group_id
            WHERE m.user_id = :userId AND m.phone_number_shown AND m.status = 'ACTIVE'
            ORDER BY lower(g.name), g.id
            """.trimIndent(),
            mapOf("userId" to userId),
        ) { row, _ -> PhoneNumberGroupDTO(row.getObject("id", UUID::class.java), row.getString("name")) }
}
