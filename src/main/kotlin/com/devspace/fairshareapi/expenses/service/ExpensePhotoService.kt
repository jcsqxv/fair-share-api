package com.devspace.fairshareapi.expenses.service

import com.devspace.fairshareapi.audit.domain.AuditAction
import com.devspace.fairshareapi.audit.domain.AuditResourceType
import com.devspace.fairshareapi.audit.service.AuditLogService
import com.devspace.fairshareapi.expenses.domain.ExpensePhoto
import com.devspace.fairshareapi.expenses.dto.ExpenseDetailDTO
import com.devspace.fairshareapi.expenses.dto.toDetailDTO
import com.devspace.fairshareapi.expenses.repository.ExpensePayerRepository
import com.devspace.fairshareapi.expenses.repository.ExpensePhotoRepository
import com.devspace.fairshareapi.expenses.repository.ExpenseRepository
import com.devspace.fairshareapi.expenses.repository.ExpenseSplitRepository
import com.devspace.fairshareapi.groups.domain.MemberRole
import com.devspace.fairshareapi.groups.service.GroupService
import com.devspace.fairshareapi.shared.exception.ArchivedGroupException
import com.devspace.fairshareapi.shared.exception.ExpenseNotFoundException
import com.devspace.fairshareapi.shared.exception.PhotoAlreadyAddedException
import com.devspace.fairshareapi.shared.exception.PhotoLimitReachedException
import com.devspace.fairshareapi.shared.exception.PhotoNotFoundException
import com.devspace.fairshareapi.shared.exception.UnauthorizedException
import com.devspace.fairshareapi.shared.idempotency.IdempotencyScope
import com.devspace.fairshareapi.shared.idempotency.IdempotencyService
import com.devspace.fairshareapi.shared.idempotency.IdempotentResult
import com.devspace.fairshareapi.shared.storage.ImageKind
import com.devspace.fairshareapi.shared.storage.ImageUploads
import com.devspace.fairshareapi.shared.storage.ImageUrls
import com.devspace.fairshareapi.users.service.UserService
import org.springframework.stereotype.Service
import org.springframework.web.multipart.MultipartFile
import java.security.MessageDigest
import java.util.UUID

/**
 * The photos on an expense. Whoever added the expense, anyone who paid it or an admin may add one; whoever added
 * a photo or an admin may remove it. Who may add is checked before the upload, so a refused request stores
 * nothing, and again under the group's lock, which every other change to the expense also takes.
 */
@Service
class ExpensePhotoService(
    private val expenseRepository: ExpenseRepository,
    private val expensePhotoRepository: ExpensePhotoRepository,
    private val expensePayerRepository: ExpensePayerRepository,
    private val expenseSplitRepository: ExpenseSplitRepository,
    private val groupService: GroupService,
    private val userService: UserService,
    private val auditLogService: AuditLogService,
    private val idempotencyService: IdempotencyService,
    private val imageUrls: ImageUrls,
    private val imageUploads: ImageUploads,
) {
    /**
     * Adds a photo at most once per [idempotencyKey], and never a file that is already on the expense. The answer is
     * always the expense as it is now, so that a retry gets links that still work.
     */
    fun addPhoto(
        groupId: UUID,
        expenseId: UUID,
        file: MultipartFile,
        idempotencyKey: UUID?,
    ): IdempotentResult<ExpenseDetailDTO> {
        val userId = userService.getAuthenticatedUserId()
        checkBeforeUpload(groupId, expenseId, userId)

        val sha256 = sha256(file.bytes)
        // The photo is part of the request, so a retry with a different photo is a different request
        val fingerprint = mapOf("groupId" to groupId, "expenseId" to expenseId, "photoSha256" to sha256)
        return imageUploads.replace(file, ImageKind.EXPENSE_PHOTO, groupId) { key ->
            // The copy and the limit are checked inside, so a retry gives the first answer, not an error
            val result =
                idempotencyService.run(userId, idempotencyKey, IdempotencyScope.EXPENSE_PHOTO_ADD, fingerprint, UUID::class.java) {
                    savePhoto(groupId, expenseId, userId, key, sha256)
                }
            // replace() deletes the key returned here: the unused upload of a replayed request
            (if (result.replayed) key else null) to IdempotentResult(currentExpense(groupId, expenseId), result.replayed)
        }
    }

    fun removePhoto(
        groupId: UUID,
        expenseId: UUID,
        photoId: UUID,
    ) {
        val userId = userService.getAuthenticatedUserId()
        groupService.internalGetActiveRole(groupId, userId) ?: throw noAccess()

        imageUploads.remove {
            val group = groupService.internalLockGroup(groupId)
            val caller = groupService.internalGetActiveMember(groupId, userId) ?: throw noAccess()
            expenseRepository.findCreatedById(expenseId, groupId) ?: throw ExpenseNotFoundException(expenseId)
            val photo = expensePhotoRepository.findByIdAndExpenseId(photoId, expenseId) ?: throw PhotoNotFoundException(photoId)
            if (photo.addedBy.id != userId && caller.role != MemberRole.ADMIN) {
                throw UnauthorizedException("Only the person who added this photo or an admin can remove it.")
            }
            group.requireNotArchived()

            expensePhotoRepository.delete(photo)
            audit(groupId, expenseId, before = photo.auditSnapshot(), after = null)
            photo.photoKey
        }
    }

    /** Only scalar queries, so no entity is loaded (and later reused, stale) before the group's lock. */
    private fun checkBeforeUpload(
        groupId: UUID,
        expenseId: UUID,
        userId: UUID,
    ) {
        val role = groupService.internalGetActiveRole(groupId, userId) ?: throw noAccess()
        val createdById = expenseRepository.findCreatedById(expenseId, groupId) ?: throw ExpenseNotFoundException(expenseId)
        requireCanAdd(userId, role, createdById, expenseId)
        if (groupService.internalIsArchived(groupId)) throw ArchivedGroupException(groupId)
    }

    private fun savePhoto(
        groupId: UUID,
        expenseId: UUID,
        userId: UUID,
        key: String,
        sha256: String,
    ): UUID {
        val group = groupService.internalLockGroup(groupId)
        val caller = groupService.internalGetActiveMember(groupId, userId) ?: throw noAccess()
        val expense = expenseRepository.findByIdAndGroupId(expenseId, groupId) ?: throw ExpenseNotFoundException(expenseId)
        requireCanAdd(userId, caller.role, expense.createdBy.id, expenseId)
        group.requireNotArchived()
        // Before the limit: removing another photo wouldn't help someone sending a copy
        if (expensePhotoRepository.existsByExpenseIdAndSha256(expenseId, sha256)) throw PhotoAlreadyAddedException()
        if (expensePhotoRepository.countByExpenseId(expenseId) >= MAX_PHOTOS) throw PhotoLimitReachedException(MAX_PHOTOS)

        val photo = ExpensePhoto(expense = expense, photoKey = key, addedBy = caller.user, sha256 = sha256)
        expensePhotoRepository.saveAndFlush(photo)
        audit(groupId, expenseId, before = null, after = photo.auditSnapshot())
        return photo.id
    }

    private fun requireCanAdd(
        userId: UUID,
        role: MemberRole,
        createdById: UUID,
        expenseId: UUID,
    ) {
        if (userId != createdById && role != MemberRole.ADMIN && !expensePayerRepository.isPayer(expenseId, userId)) {
            throw UnauthorizedException(
                "Only the person who added this expense, someone who paid it or an admin can add a photo to it.",
            )
        }
    }

    private fun currentExpense(
        groupId: UUID,
        expenseId: UUID,
    ): ExpenseDetailDTO {
        val expense = expenseRepository.findByIdAndGroupId(expenseId, groupId) ?: throw ExpenseNotFoundException(expenseId)
        return expense.toDetailDTO(
            expensePayerRepository.findAllWithUserByExpenseId(expenseId),
            expenseSplitRepository.findAllWithUserByExpenseId(expenseId),
            expensePhotoRepository.findAllWithUserByExpenseId(expenseId),
            imageUrls,
        )
    }

    private fun noAccess() = UnauthorizedException("You do not have access to this group.")

    private fun ExpensePhoto.auditSnapshot() = mapOf("photoId" to id, "photoKey" to photoKey, "photoAddedBy" to addedBy.id)

    private fun audit(
        groupId: UUID,
        expenseId: UUID,
        before: Map<String, Any?>?,
        after: Map<String, Any?>?,
    ) {
        auditLogService.log(
            groupId = groupId,
            action = AuditAction.EXPENSE_UPDATED,
            resourceType = AuditResourceType.EXPENSE,
            resourceId = expenseId,
            beforeState = before,
            afterState = after,
        )
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private companion object {
        const val MAX_PHOTOS = 5
    }
}
