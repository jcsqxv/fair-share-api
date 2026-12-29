package com.devspace.fairshareapi.users.service

import com.devspace.fairshareapi.audit.domain.AuditAction
import com.devspace.fairshareapi.audit.domain.AuditResourceType
import com.devspace.fairshareapi.audit.service.AuditLogService
import com.devspace.fairshareapi.comments.service.CommentService
import com.devspace.fairshareapi.groups.service.GroupService
import com.devspace.fairshareapi.shared.storage.ImageUploads
import com.devspace.fairshareapi.users.domain.DELETED_USER_NAME
import com.devspace.fairshareapi.users.repository.UserRepository
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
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
    private val imageUploads: ImageUploads,
    private val auditLogService: AuditLogService,
    private val commentService: CommentService,
    private val jdbcTemplate: NamedParameterJdbcTemplate,
) {
    @Transactional
    fun deleteAccount() {
        // Locked first, so no change made to the account at the same moment is left behind
        val user = userService.internalLockAuthenticatedUser()
        val now = Instant.now()

        // Throws, changing nothing, while any group blocks leaving
        groupService.internalLeaveAllForDeletion(user.id)

        // Tokens issued before now are refused; the links go, so the same login can sign up afresh
        user.externalIdentities.forEach { deletedIdentities.record(it.providerName, it.externalSubject, now) }
        user.externalIdentities.clear()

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
}
