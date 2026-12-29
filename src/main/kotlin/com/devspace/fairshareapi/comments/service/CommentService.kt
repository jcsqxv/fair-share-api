package com.devspace.fairshareapi.comments.service

import com.devspace.fairshareapi.comments.domain.Comment
import com.devspace.fairshareapi.comments.domain.CommentDeletion
import com.devspace.fairshareapi.comments.domain.CommentedOn
import com.devspace.fairshareapi.comments.dto.CommentDTO
import com.devspace.fairshareapi.comments.dto.CommentRequest
import com.devspace.fairshareapi.comments.repository.CommentRepository
import com.devspace.fairshareapi.expenses.objections.repository.ExpenseObjectionRepository
import com.devspace.fairshareapi.expenses.repository.ExpensePayerRepository
import com.devspace.fairshareapi.expenses.repository.ExpenseRepository
import com.devspace.fairshareapi.groups.domain.MemberRole
import com.devspace.fairshareapi.groups.service.GroupService
import com.devspace.fairshareapi.settlements.repository.SettlementRepository
import com.devspace.fairshareapi.shared.exception.BadRequestException
import com.devspace.fairshareapi.shared.exception.CommentNotFoundException
import com.devspace.fairshareapi.shared.exception.ExpenseNotFoundException
import com.devspace.fairshareapi.shared.exception.SettlementNotFoundException
import com.devspace.fairshareapi.shared.exception.UnauthorizedException
import com.devspace.fairshareapi.shared.idempotency.IdempotencyScope
import com.devspace.fairshareapi.shared.idempotency.IdempotencyService
import com.devspace.fairshareapi.shared.idempotency.IdempotentResult
import com.devspace.fairshareapi.shared.storage.ImageUrls
import com.devspace.fairshareapi.users.dto.UserSummaryDTO
import com.devspace.fairshareapi.users.service.UserService
import org.springframework.data.domain.Page
import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.Pageable
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * Comments on expenses and payments, for every active member of the group. They change nothing about the money: only
 * the comment and the notifications about it are written, never the expense, the payment or a balance. They aren't in
 * the group's activity, and what was said is never logged.
 */
@Service
class CommentService(
    private val commentRepository: CommentRepository,
    private val commentNotices: CommentNotices,
    private val expenseRepository: ExpenseRepository,
    private val expensePayerRepository: ExpensePayerRepository,
    private val objectionRepository: ExpenseObjectionRepository,
    private val settlementRepository: SettlementRepository,
    private val groupService: GroupService,
    private val userService: UserService,
    private val idempotencyService: IdempotencyService,
    private val imageUrls: ImageUrls,
) {
    /** A page of the comments, newest first, with a trace of each deleted one. Also on a deleted expense. */
    @Transactional(readOnly = true)
    fun getComments(
        groupId: UUID,
        on: CommentedOn,
        onId: UUID,
        pageable: Pageable,
    ): Page<CommentDTO> {
        val callerId = userService.getAuthenticatedUserId()
        val role = groupService.internalGetActiveRole(groupId, callerId) ?: throw noAccess()
        requireExists(groupId, on, onId)
        if (pageable.sort.isSorted) {
            throw BadRequestException("INVALID_SORT", "Comments are always listed newest first, so sort is not supported.")
        }
        val page = PageRequest.of(pageable.pageNumber, minOf(pageable.pageSize, MAX_PAGE_SIZE))
        val comments =
            when (on) {
                CommentedOn.EXPENSE -> commentRepository.findAllByExpenseIdOrderByCreatedAtDescIdDesc(onId, page)
                CommentedOn.SETTLEMENT -> commentRepository.findAllBySettlementIdOrderByCreatedAtDescIdDesc(onId, page)
            }
        return comments.map { it.toDTO(callerId, role) }
    }

    /**
     * Adds a comment at most once per [idempotencyKey]. Only its id is kept with the key, never its text, so a repeat
     * gets the comment as it is now, which may be the trace of a deleted one.
     */
    @Transactional
    fun addComment(
        groupId: UUID,
        on: CommentedOn,
        onId: UUID,
        request: CommentRequest,
        idempotencyKey: UUID?,
    ): IdempotentResult<CommentDTO> {
        val callerId = userService.getAuthenticatedUserId()
        val role = groupService.internalGetActiveRole(groupId, callerId) ?: throw noAccess()

        val fingerprint = mapOf("groupId" to groupId, "on" to on, "onId" to onId, "body" to request)
        val result =
            idempotencyService.run(callerId, idempotencyKey, IdempotencyScope.COMMENT_ADD, fingerprint, UUID::class.java) {
                save(groupId, on, onId, callerId, request.text!!)
            }
        val comment = commentRepository.findById(result.body).orElseThrow { CommentNotFoundException(result.body) }
        return IdempotentResult(comment.toDTO(callerId, role), result.replayed)
    }

    /**
     * Deletes what a comment said, for good, and leaves a trace of it. Also in an archived group and on a deleted
     * expense. Deleting it again changes nothing, whoever deleted it first.
     */
    @Transactional
    fun deleteComment(
        groupId: UUID,
        on: CommentedOn,
        onId: UUID,
        commentId: UUID,
    ) {
        val callerId = userService.getAuthenticatedUserId()
        groupService.internalGetActiveRole(groupId, callerId) ?: throw noAccess()
        groupService.internalLockGroup(groupId)
        val role = groupService.internalGetActiveRole(groupId, callerId) ?: throw noAccess()

        requireExists(groupId, on, onId)
        val comment =
            commentRepository
                .findById(commentId)
                .filter { onId == if (on == CommentedOn.EXPENSE) it.expenseId else it.settlementId }
                .orElseThrow { CommentNotFoundException(commentId) }
        val own = comment.author.id == callerId
        if (!own && role != MemberRole.ADMIN) {
            throw UnauthorizedException("Only the person who wrote this comment or an admin can delete it.")
        }

        val deletion = if (own) CommentDeletion.BY_AUTHOR else CommentDeletion.BY_ADMIN
        if (commentRepository.deleteText(commentId, deletion) == 1) commentNotices.removeDeleted(listOf(commentId))
    }

    /** Deletes what [userId] said in every group, also those they left, when they delete their account. */
    @Transactional(propagation = Propagation.MANDATORY)
    internal fun internalDeleteAllBy(userId: UUID) = commentNotices.removeDeleted(commentRepository.deleteAllTextsBy(userId))

    private fun save(
        groupId: UUID,
        on: CommentedOn,
        onId: UUID,
        callerId: UUID,
        text: String,
    ): UUID {
        // Under the group's lock, so nobody leaves, the expense isn't deleted and the group isn't archived meanwhile
        val group = groupService.internalLockGroup(groupId)
        val caller = groupService.internalGetActiveMember(groupId, callerId) ?: throw noAccess()
        val involved =
            when (on) {
                CommentedOn.EXPENSE -> involvedInExpense(groupId, onId)
                CommentedOn.SETTLEMENT -> involvedInSettlement(groupId, onId)
            }
        group.requireNotArchived()

        val comment =
            commentRepository.saveAndFlush(
                Comment(
                    expenseId = onId.takeIf { on == CommentedOn.EXPENSE },
                    settlementId = onId.takeIf { on == CommentedOn.SETTLEMENT },
                    author = caller.user,
                    text = text,
                    createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS),
                ),
            )
        val told = involved.toSet().intersect(groupService.internalGetActiveUserIds(groupId)) - callerId
        commentNotices.tell(told, comment, on, onId, groupId)
        return comment.id
    }

    /** Whoever added it, its payers, everyone with an open objection to it and everyone whose comment is still there. */
    private fun involvedInExpense(
        groupId: UUID,
        expenseId: UUID,
    ): List<UUID> {
        val expense = expenseRepository.findByIdAndGroupId(expenseId, groupId) ?: throw ExpenseNotFoundException(expenseId)
        return expensePayerRepository.findAllWithUserByExpenseId(expenseId).map { it.user.id } +
            objectionRepository.findAllWithPeopleByExpenseId(expenseId).filter { it.isOpen }.map { it.user.id } +
            commentRepository.findAuthorIdsOnExpense(expenseId) +
            expense.createdBy.id
    }

    /** The two people of the payment and everyone whose comment is still there. */
    private fun involvedInSettlement(
        groupId: UUID,
        settlementId: UUID,
    ): List<UUID> {
        val settlement =
            settlementRepository.findByIdAndGroupId(settlementId, groupId) ?: throw SettlementNotFoundException(settlementId)
        return commentRepository.findAuthorIdsOnSettlement(settlementId) + settlement.payerId + settlement.recipientId
    }

    private fun requireExists(
        groupId: UUID,
        on: CommentedOn,
        onId: UUID,
    ) {
        when (on) {
            CommentedOn.EXPENSE -> {
                expenseRepository.findByIdAndGroupIdIncludingDeleted(onId, groupId) ?: throw ExpenseNotFoundException(onId)
            }

            CommentedOn.SETTLEMENT -> {
                settlementRepository.findByIdAndGroupId(onId, groupId) ?: throw SettlementNotFoundException(onId)
            }
        }
    }

    private fun Comment.toDTO(
        callerId: UUID,
        role: MemberRole,
    ) = CommentDTO(
        id = id,
        author = UserSummaryDTO(author, imageUrls.avatar(author)),
        createdAt = createdAt,
        text = text,
        deletion = deletion,
        canDelete = deletion == null && (author.id == callerId || role == MemberRole.ADMIN),
    )

    private fun noAccess() = UnauthorizedException("You do not have access to this group.")

    private companion object {
        const val MAX_PAGE_SIZE = 50
    }
}
