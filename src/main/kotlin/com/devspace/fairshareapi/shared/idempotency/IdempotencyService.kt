package com.devspace.fairshareapi.shared.idempotency

import com.devspace.fairshareapi.shared.exception.IdempotencyKeyReusedException
import org.springframework.beans.factory.annotation.Value
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.security.MessageDigest
import java.sql.Timestamp
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** What an operation returned, and whether it was replayed from an earlier request with the same key. */
data class IdempotentResult<T>(
    val body: T,
    val replayed: Boolean,
)

/** The operations that accept an Idempotency-Key; a key used for one can't be reused for another. */
enum class IdempotencyScope {
    EXPENSE_CREATE,
    EXPENSE_PHOTO_ADD,
    SETTLEMENT_CREATE,
    SETTLEMENT_PROOF_SEND,
    RECURRING_EXPENSE_CREATE,
    COMMENT_ADD,
}

/**
 * Runs a create at most once per user and key. The key is claimed as the first statement of the
 * caller's transaction and the result stored before it commits, so:
 * - a repeat with the same request gets the stored result;
 * - a repeat with a different request is refused;
 * - a duplicate sent at the same moment waits on the claimed row, then gets the stored result;
 * - a create that fails rolls its key back, so it can be retried.
 */
@Service
class IdempotencyService(
    private val jdbcTemplate: JdbcTemplate,
    private val objectMapper: ObjectMapper,
    @Value($$"${app.idempotency.ttl:PT24H}") private val ttl: Duration,
) {
    @Transactional(propagation = Propagation.MANDATORY)
    fun <T : Any> run(
        userId: UUID,
        key: UUID?,
        scope: IdempotencyScope,
        request: Any,
        resultType: Class<T>,
        action: () -> T,
    ): IdempotentResult<T> {
        if (key == null) return IdempotentResult(action(), replayed = false)

        val hash = sha256(objectMapper.writeValueAsString(request))
        // An expired key is free again, even before the clean-up job deletes it
        jdbcTemplate.update(
            "DELETE FROM idempotency_keys WHERE user_id = ? AND idempotency_key = ? AND created_at < ?",
            userId,
            key,
            Timestamp.from(expiry()),
        )
        // Waits here if another transaction has claimed the same key and not yet committed
        val claimed =
            jdbcTemplate.update(
                """
                INSERT INTO idempotency_keys (user_id, idempotency_key, scope, request_hash)
                VALUES (?, ?, ?, ?) ON CONFLICT (user_id, idempotency_key) DO NOTHING
                """.trimIndent(),
                userId,
                key,
                scope.name,
                hash,
            ) == 1

        if (!claimed) return IdempotentResult(storedResult(userId, key, scope, hash, resultType), replayed = true)

        val result = action()
        jdbcTemplate.update(
            "UPDATE idempotency_keys SET response = ?::jsonb WHERE user_id = ? AND idempotency_key = ?",
            objectMapper.writeValueAsString(result),
            userId,
            key,
        )
        return IdempotentResult(result, replayed = false)
    }

    @Transactional
    fun deleteExpired(): Int = jdbcTemplate.update("DELETE FROM idempotency_keys WHERE created_at < ?", Timestamp.from(expiry()))

    private fun <T : Any> storedResult(
        userId: UUID,
        key: UUID,
        scope: IdempotencyScope,
        hash: String,
        resultType: Class<T>,
    ): T {
        val stored =
            jdbcTemplate
                .query(
                    "SELECT scope, request_hash, response::text AS response FROM idempotency_keys WHERE user_id = ? AND idempotency_key = ?",
                    { rs, _ -> Triple(rs.getString("scope"), rs.getString("request_hash"), rs.getString("response")) },
                    userId,
                    key,
                ).firstOrNull()
                // Deleted by the clean-up job between the claim and this read: rare, and safe to retry
                ?: throw IllegalStateException("Idempotency key $key vanished while being read; retry the request")

        val (storedScope, storedHash, response) = stored
        if (storedScope != scope.name || storedHash != hash) throw IdempotencyKeyReusedException()
        // The response is written before the first request commits, so a committed row always has one
        return objectMapper.readValue(checkNotNull(response), resultType)
    }

    private fun expiry(): Instant = Instant.now().minus(ttl)

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }
}
