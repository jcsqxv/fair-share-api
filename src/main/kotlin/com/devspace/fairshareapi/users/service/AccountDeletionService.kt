package com.devspace.fairshareapi.users.service

import com.devspace.fairshareapi.audit.domain.AuditAction
import com.devspace.fairshareapi.audit.domain.AuditResourceType
import com.devspace.fairshareapi.audit.service.AuditLogService
import com.devspace.fairshareapi.comments.service.CommentService
import com.devspace.fairshareapi.groups.service.GroupService
import com.devspace.fairshareapi.shared.exception.FreshSignInRequiredException
import com.devspace.fairshareapi.shared.storage.ImageUploads
import com.devspace.fairshareapi.users.domain.DELETED_USER_NAME
import com.devspace.fairshareapi.users.dto.AccountDeletionDTO
import com.devspace.fairshareapi.users.repository.UserRepository
import com.devspace.fairshareapi.users.security.KnownTokens
import org.springframework.beans.factory.annotation.Value
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.time.Instant

/**
 * Deletes the caller's account at once. The row stays, anonymised, because expenses, splits,
 * settlements and the audit log refer to it: other members go on seeing correct balances and history,
 * under "Deleted user". Everything that is only about the person is removed.
 */
@Service
class AccountDeletionService(
    private val userService: UserService,
    private val userRepository: UserRepository,
    private val groupService: GroupService,
    private val deletedIdentities: DeletedIdentities,
    private val knownTokens: KnownTokens,
    private val imageUploads: ImageUploads,
    private val auditLogService: AuditLogService,
    private val commentService: CommentService,
    private val jdbcTemplate: NamedParameterJdbcTemplate,
    private val transactionTemplate: TransactionTemplate,
    private val signInDeletion: SignInDeletion,
    @param:Value($$"${app.account-deletion.max-sign-in-age}") private val maxSignInAge: Duration,
) {
    /**
     * Deletes the account of the caller, whose access token is [token], and then what they sign in with. The second
     * can fail, and the account stays deleted all the same: only what is saved for good is worth deleting a sign-in for.
     */
    fun deleteAccount(token: Jwt): AccountDeletionDTO {
        if (!isFreshSignIn(token)) throw FreshSignInRequiredException()
        transactionTemplate.executeWithoutResult { deleteAccountData() }
        return AccountDeletionDTO(signInDeleted = signInDeletion.delete(token.tokenValue))
    }

    /** By when the person signed in, not when the token was issued, which is later for a refreshed one. */
    private fun isFreshSignIn(token: Jwt): Boolean {
        val signedInAt = token.getClaim<Any>("auth_time") as? Number ?: return false
        val age = Duration.between(Instant.ofEpochSecond(signedInAt.toLong()), Instant.now())
        // Keycloak's clock may be a little ahead
        return age <= maxSignInAge && age >= CLOCK_DIFFERENCE.negated()
    }

    private fun deleteAccountData() {
        // Locked first, so no change made to the account at the same moment is left behind
        val user = userService.internalLockAuthenticatedUser()
        val now = Instant.now()

        // Throws, changing nothing, while any group blocks leaving
        groupService.internalLeaveAllForDeletion(user.id)

        // Tokens issued before now are refused; the links go, so the same login can sign up afresh
        user.externalIdentities.forEach { deletedIdentities.record(it.providerName, it.externalSubject, now) }
        user.externalIdentities.clear()
        // Before the images are deleted, which can take a while
        knownTokens.forgetAfterCommit(user.id)

        imageUploads.deleteAfterCommit(listOfNotNull(user.avatarKey))
        user.apply {
            displayName = DELETED_USER_NAME
            email = "deleted-$id@deleted.invalid"
            avatarKey = null
            providerAvatarUrl = null
            activityEmails = false
            reminderEmails = false
            phoneNumber = null
            emailFromTokenAt = null
            profileLastUpdatedBy = "ACCOUNT_DELETION"
            deletedAt = now
        }
        userRepository.save(user)

        auditLogService.log(
            groupId = null,
            action = AuditAction.ACCOUNT_DELETED,
            resourceType = AuditResourceType.USER,
            resourceId = user.id,
            beforeState = null,
            afterState = mapOf("deletedAt" to now.toString()),
        )
        // Write the entity changes first, so the SQL below also clears this request's audit entries
        userRepository.flush()

        val params = mapOf("userId" to user.id)
        listOf(
            "DELETE FROM notifications WHERE user_id = :userId",
            "DELETE FROM email_outbox WHERE user_id = :userId",
            "DELETE FROM idempotency_keys WHERE user_id = :userId",
            "DELETE FROM payment_details WHERE user_id = :userId",
            "DELETE FROM user_seen WHERE user_id = :userId",
            // Decided requests stay as the group's record of who let whom in
            "DELETE FROM group_join_requests WHERE user_id = :userId AND status = 'PENDING'",
            // The only change ever made to the audit log: the IP addresses the person acted from
            "UPDATE audit_logs SET ip_address = NULL WHERE actor_id = :userId AND ip_address IS NOT NULL",
        ).forEach { jdbcTemplate.update(it, params) }
        commentService.internalDeleteAllBy(user.id)
    }

    private companion object {
        val CLOCK_DIFFERENCE: Duration = Duration.ofMinutes(1)
    }
}
