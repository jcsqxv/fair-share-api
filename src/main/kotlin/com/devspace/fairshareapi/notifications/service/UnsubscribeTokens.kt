package com.devspace.fairshareapi.notifications.service

import com.devspace.fairshareapi.notifications.domain.EmailCategory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Signs the unsubscribe links in emails (FS-041): `<userId>.<category>.<HMAC-SHA256>`. A link turns off
 * one kind of email for one person, works without logging in and never expires, so it carries no other
 * power; changing either part breaks the signature.
 */
@Component
class UnsubscribeTokens(
    @param:Value($$"${app.email.unsubscribe-secret}") secret: String,
) {
    private val key = SecretKeySpec(secret.toByteArray(), ALGORITHM)

    init {
        require(secret.length >= MIN_SECRET_LENGTH) { "app.email.unsubscribe-secret must be at least $MIN_SECRET_LENGTH characters" }
    }

    fun issue(
        userId: UUID,
        category: EmailCategory,
    ): String {
        val payload = "$userId.${category.name}"
        return "$payload.${sign(payload)}"
    }

    /** The person and kind of email a token names, or null if it isn't one this server signed. */
    fun verify(token: String): Pair<UUID, EmailCategory>? {
        val parts = token.split('.')
        if (parts.size != 3) return null
        val (userPart, categoryPart, signature) = parts
        val payload = "$userPart.$categoryPart"
        if (!MessageDigest.isEqual(sign(payload).toByteArray(), signature.toByteArray())) return null

        val userId = runCatching { UUID.fromString(userPart) }.getOrNull() ?: return null
        val category = EmailCategory.entries.firstOrNull { it.name == categoryPart } ?: return null
        return userId to category
    }

    private fun sign(payload: String): String {
        val mac = Mac.getInstance(ALGORITHM).apply { init(key) }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(payload.toByteArray()))
    }

    private companion object {
        const val ALGORITHM = "HmacSHA256"
        const val MIN_SECRET_LENGTH = 32
    }
}
