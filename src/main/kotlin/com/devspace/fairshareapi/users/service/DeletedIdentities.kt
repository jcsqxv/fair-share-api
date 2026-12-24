package com.devspace.fairshareapi.users.service

import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Component
import java.security.MessageDigest
import java.sql.Timestamp
import java.time.Instant
import java.util.HexFormat

/**
 * Logins whose account was deleted (FS-055), stored only as a hash of provider and subject, never the
 * subject itself. A token issued at or before the deletion is refused; a later sign-in starts afresh.
 */
@Component
class DeletedIdentities(
    private val jdbcTemplate: NamedParameterJdbcTemplate,
) {
    fun record(
        provider: String,
        subject: String,
        deletedAt: Instant,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO deleted_identities (subject_hash, deleted_at) VALUES (:hash, :deletedAt)
            ON CONFLICT (subject_hash) DO UPDATE SET deleted_at = EXCLUDED.deleted_at
            """.trimIndent(),
            mapOf("hash" to hash(provider, subject), "deletedAt" to Timestamp.from(deletedAt)),
        )
    }

    /** Whether a token for this login, issued at [issuedAt], predates the account's deletion. */
    fun isRevoked(
        provider: String,
        subject: String,
        issuedAt: Instant?,
    ): Boolean {
        val deletedAt =
            jdbcTemplate
                .queryForList(
                    "SELECT deleted_at FROM deleted_identities WHERE subject_hash = :hash",
                    mapOf("hash" to hash(provider, subject)),
                    Timestamp::class.java,
                ).singleOrNull()
                ?.toInstant() ?: return false
        return issuedAt == null || !issuedAt.isAfter(deletedAt)
    }

    private fun hash(
        provider: String,
        subject: String,
    ): String = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest("$provider:$subject".toByteArray()))
}
