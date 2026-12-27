package com.devspace.fairshareapi.expenses.service

import com.devspace.fairshareapi.audit.domain.AuditAction
import com.devspace.fairshareapi.audit.domain.AuditResourceType
import com.devspace.fairshareapi.audit.service.AuditLogService
import com.devspace.fairshareapi.expenses.domain.ExpensePayer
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
import com.devspace.fairshareapi.shared.exception.PayerNotFoundException
import com.devspace.fairshareapi.shared.exception.UnauthorizedException
import com.devspace.fairshareapi.shared.storage.ImageKind
import com.devspace.fairshareapi.shared.storage.ImageUploads
import com.devspace.fairshareapi.shared.storage.ImageUrls
import com.devspace.fairshareapi.users.service.UserService
import org.springframework.stereotype.Service
import org.springframework.web.multipart.MultipartFile
import java.util.UUID

/**
 * A payer's optional proof of what they paid towards an expense. Only that payer or an admin
 * may change it. As with receipts, every check runs before the upload, so a refused request stores
 * nothing, and again under the group's lock, which edits and deletes also take.
 */
@Service
class PayerProofService(
    private val expenseRepository: ExpenseRepository,
    private val expensePayerRepository: ExpensePayerRepository,
    private val expenseSplitRepository: ExpenseSplitRepository,
    private val expensePhotoRepository: ExpensePhotoRepository,
    private val groupService: GroupService,
    private val userService: UserService,
    private val auditLogService: AuditLogService,
    private val imageUrls: ImageUrls,
    private val imageUploads: ImageUploads,
) {
    fun attachProof(
        groupId: UUID,
        expenseId: UUID,
        payerId: UUID,
        file: MultipartFile,
    ): ExpenseDetailDTO {
        val userId = userService.getAuthenticatedUserId()
        checkBeforeUpload(groupId, expenseId, payerId, userId)

        return imageUploads.replace(file, ImageKind.PAYMENT_PROOF, groupId) { newKey ->
            val payer = lockedPayer(groupId, expenseId, payerId, userId)
            val previous = payer.proofKey
            payer.proofKey = newKey
            expensePayerRepository.saveAndFlush(payer)
            audit(groupId, expenseId, payerId, previous, newKey)
            val expense = expenseRepository.findByIdAndGroupId(expenseId, groupId) ?: throw ExpenseNotFoundException(expenseId)
            previous to
                expense.toDetailDTO(
                    expensePayerRepository.findAllWithUserByExpenseId(expenseId),
                    expenseSplitRepository.findAllWithUserByExpenseId(expenseId),
                    expensePhotoRepository.findAllWithUserByExpenseId(expenseId),
                    imageUrls,
                )
        }
    }

    fun removeProof(
        groupId: UUID,
        expenseId: UUID,
        payerId: UUID,
    ) {
        val userId = userService.getAuthenticatedUserId()
        checkBeforeUpload(groupId, expenseId, payerId, userId)

        imageUploads.remove {
            val payer = lockedPayer(groupId, expenseId, payerId, userId)
            val previous = payer.proofKey ?: return@remove null
            payer.proofKey = null
            expensePayerRepository.saveAndFlush(payer)
            audit(groupId, expenseId, payerId, previous, null)
            previous
        }
    }

    /** Only scalar queries, so no entity is loaded (and later reused, stale) before the group's lock. */
    private fun checkBeforeUpload(
        groupId: UUID,
        expenseId: UUID,
        payerId: UUID,
        userId: UUID,
    ) {
        val role = groupService.internalGetActiveRole(groupId, userId) ?: throw noAccess()
        requireCanChange(userId, role, payerId)
        expenseRepository.findCreatedById(expenseId, groupId) ?: throw ExpenseNotFoundException(expenseId)
        if (!expensePayerRepository.isPayer(expenseId, payerId)) throw PayerNotFoundException(payerId)
        if (groupService.internalIsArchived(groupId)) throw ArchivedGroupException(groupId)
    }

    private fun lockedPayer(
        groupId: UUID,
        expenseId: UUID,
        payerId: UUID,
        userId: UUID,
    ): ExpensePayer {
        val group = groupService.internalLockGroup(groupId)
        val caller = groupService.internalGetActiveMember(groupId, userId) ?: throw noAccess()
        requireCanChange(userId, caller.role, payerId)
        expenseRepository.findCreatedById(expenseId, groupId) ?: throw ExpenseNotFoundException(expenseId)
        val payer = expensePayerRepository.findByExpenseIdAndUserId(expenseId, payerId) ?: throw PayerNotFoundException(payerId)
        group.requireNotArchived()
        return payer
    }

    private fun requireCanChange(
        userId: UUID,
        role: MemberRole,
        payerId: UUID,
    ) {
        if (userId != payerId && role != MemberRole.ADMIN) {
            throw UnauthorizedException("Only the person who paid or an admin can change their proof of payment.")
        }
    }

    private fun noAccess() = UnauthorizedException("You do not have access to this group.")

    private fun audit(
        groupId: UUID,
        expenseId: UUID,
        payerId: UUID,
        previousKey: String?,
        newKey: String?,
    ) {
        auditLogService.log(
            groupId = groupId,
            action = AuditAction.EXPENSE_UPDATED,
            resourceType = AuditResourceType.EXPENSE,
            resourceId = expenseId,
            beforeState = mapOf("payerId" to payerId, "proofKey" to previousKey),
            afterState = mapOf("payerId" to payerId, "proofKey" to newKey),
        )
    }
}
