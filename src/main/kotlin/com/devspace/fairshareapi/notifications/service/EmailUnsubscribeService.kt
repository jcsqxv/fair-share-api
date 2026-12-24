package com.devspace.fairshareapi.notifications.service

import com.devspace.fairshareapi.notifications.domain.EmailCategory
import com.devspace.fairshareapi.shared.exception.BadRequestException
import com.devspace.fairshareapi.users.repository.UserRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class EmailUnsubscribeService(
    private val tokens: UnsubscribeTokens,
    private val userRepository: UserRepository,
) {
    /** Turns off the kind of email [token] names for its person; repeating it changes nothing. */
    @Transactional
    fun unsubscribe(token: String): EmailCategory {
        val (userId, category) =
            tokens.verify(token) ?: throw BadRequestException("INVALID_UNSUBSCRIBE_TOKEN", "This unsubscribe link is not valid.")

        // A deleted account gets no email anyway
        userRepository.findById(userId).ifPresent {
            when (category) {
                EmailCategory.ACTIVITY -> it.activityEmails = false
                EmailCategory.REMINDERS -> it.reminderEmails = false
            }
        }
        return category
    }
}
