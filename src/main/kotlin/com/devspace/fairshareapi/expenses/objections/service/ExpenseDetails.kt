package com.devspace.fairshareapi.expenses.objections.service

import com.devspace.fairshareapi.comments.repository.CommentRepository
import com.devspace.fairshareapi.expenses.domain.Expense
import com.devspace.fairshareapi.expenses.domain.ExpensePayer
import com.devspace.fairshareapi.expenses.domain.ExpenseSplit
import com.devspace.fairshareapi.expenses.dto.ExpenseDetailDTO
import com.devspace.fairshareapi.expenses.dto.toDetailDTO
import com.devspace.fairshareapi.expenses.objections.dto.ExpenseObjectionDTO
import com.devspace.fairshareapi.expenses.objections.repository.ExpenseObjectionRepository
import com.devspace.fairshareapi.expenses.repository.ExpensePhotoRepository
import com.devspace.fairshareapi.groups.domain.GroupStatus
import com.devspace.fairshareapi.shared.storage.ImageUrls
import com.devspace.fairshareapi.users.domain.User
import com.devspace.fairshareapi.users.dto.UserSummaryDTO
import org.springframework.stereotype.Component
import java.util.UUID

/** An expense's details as one active member sees them: with its photos, its objections, how many comments it has and what they may do. */
@Component
class ExpenseDetails(
    private val expensePhotoRepository: ExpensePhotoRepository,
    private val objectionRepository: ExpenseObjectionRepository,
    private val commentRepository: CommentRepository,
    private val rules: ObjectionRules,
    private val imageUrls: ImageUrls,
) {
    fun of(
        expense: Expense,
        payers: List<ExpensePayer>,
        splits: List<ExpenseSplit>,
        callerId: UUID,
    ): ExpenseDetailDTO {
        val photos = expensePhotoRepository.findAllWithUserByExpenseId(expense.id)
        val objections = objectionRepository.findAllWithPeopleByExpenseId(expense.id)
        val canChange = expense.deletedAt == null && expense.group.status == GroupStatus.ACTIVE
        return expense.toDetailDTO(payers, splits, photos, imageUrls).copy(
            commentCount = commentRepository.countByExpenseIdAndDeletionIsNull(expense.id),
            canObject = canChange && rules.refusalToObject(expense, payers, splits, objections, callerId) == null,
            objections =
                objections.map {
                    ExpenseObjectionDTO(
                        id = it.id,
                        person = summary(it.user),
                        reason = it.reason,
                        createdAt = it.createdAt,
                        status = it.status,
                        answer = it.answer,
                        answeredBy = it.answeredBy?.let(::summary),
                        answeredAt = it.answeredAt,
                        insistedAt = it.insistedAt,
                        endedAt = it.endedAt,
                        canAnswer = canChange && rules.canAnswer(it, expense, payers, callerId),
                        canAccept = canChange && rules.canAccept(it, callerId),
                        canInsist = canChange && rules.canInsist(it, callerId),
                    )
                },
        )
    }

    private fun summary(user: User) = UserSummaryDTO(user, imageUrls.avatar(user))
}
