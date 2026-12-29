package com.devspace.fairshareapi.users.security

import com.github.benmanes.caffeine.cache.Cache
import com.github.benmanes.caffeine.cache.Caffeine
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.security.MessageDigest
import java.time.Duration
import java.util.HexFormat
import java.util.UUID

/**
 * Remembers for a minute who a token belongs to, so the requests that open one page don't each ask the database.
 * Only for tokens that were checked already, which happens on every request. A new name, email or picture comes with
 * a new token, so it is never missed.
 *
 * Deleting an account works at once on the machine that does it. This is kept in memory, so with more than one
 * machine a deleted account's token could work for up to 60 seconds on the others.
 */
@Component
class KnownTokens {
    // By the token's hash, so no token that still works is kept in memory
    private val people: Cache<String, UserPrincipal> =
        Caffeine
            .newBuilder()
            .maximumSize(10_000)
            .expireAfterWrite(Duration.ofSeconds(60))
            .build()

    // Without a maximum size, as one pushed out early would let a token of that person be remembered again
    private val deleted: Cache<UUID, Boolean> = Caffeine.newBuilder().expireAfterWrite(Duration.ofMinutes(5)).build()

    /** Whoever [token] belongs to, from [lookUp] unless it was remembered. If [lookUp] throws, nothing is. */
    fun personOf(
        token: String,
        lookUp: () -> UserPrincipal,
    ): UserPrincipal {
        val key = hash(token)
        people.getIfPresent(key)?.let { if (!isDeleted(it)) return it }

        val person = lookUp()
        // The account may have been deleted since. If that happens right after this check, the one above still
        // refuses the entry, which is gone long before the deletion is forgotten
        if (!isDeleted(person)) people.put(key, person)
        return person
    }

    /** Once the current transaction has deleted the account, leaves its tokens to the database again. */
    fun forgetAfterCommit(userId: UUID) {
        TransactionSynchronizationManager.registerSynchronization(
            object : TransactionSynchronization {
                override fun afterCommit() = forget(userId)
            },
        )
    }

    internal fun forget(userId: UUID) {
        deleted.put(userId, true)
        people.asMap().values.removeIf { it.getUserId() == userId }
    }

    private fun isDeleted(person: UserPrincipal): Boolean = deleted.getIfPresent(person.getUserId()) != null

    private fun hash(token: String): String = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.toByteArray()))
}
