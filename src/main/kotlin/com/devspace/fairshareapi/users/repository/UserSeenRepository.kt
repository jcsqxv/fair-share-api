package com.devspace.fairshareapi.users.repository

import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

/** The names of what each person has been shown. Plain SQL, as a row is only ever added or removed. */
@Repository
class UserSeenRepository(
    private val jdbcTemplate: NamedParameterJdbcTemplate,
) {
    /** In the same order every time, whatever the database's locale. */
    fun findNames(userId: UUID): List<String> =
        jdbcTemplate.query(
            """SELECT name FROM user_seen WHERE user_id = :userId ORDER BY name COLLATE "C"""",
            mapOf("userId" to userId),
        ) { row, _ -> row.getString("name") }

    /**
     * Holds the person's row until the transaction ends, so their marks are added one at a time and
     * none is added while the account is being deleted. False if the account is already deleted.
     */
    fun lockAccount(userId: UUID): Boolean =
        jdbcTemplate
            .queryForList(
                "SELECT id FROM users WHERE id = :userId AND deleted_at IS NULL FOR NO KEY UPDATE",
                mapOf("userId" to userId),
                UUID::class.java,
            ).isNotEmpty()

    /** False if the name was already there. */
    fun add(
        userId: UUID,
        name: String,
    ): Boolean =
        jdbcTemplate.update(
            "INSERT INTO user_seen (user_id, name) VALUES (:userId, :name) ON CONFLICT DO NOTHING",
            mapOf("userId" to userId, "name" to name),
        ) == 1

    fun count(userId: UUID): Int =
        jdbcTemplate.queryForObject(
            "SELECT count(*) FROM user_seen WHERE user_id = :userId",
            mapOf("userId" to userId),
            Int::class.java,
        )!!
}
