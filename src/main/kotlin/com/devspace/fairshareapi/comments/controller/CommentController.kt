package com.devspace.fairshareapi.comments.controller

import com.devspace.fairshareapi.comments.domain.CommentedOn
import com.devspace.fairshareapi.comments.dto.CommentDTO
import com.devspace.fairshareapi.comments.dto.CommentRequest
import com.devspace.fairshareapi.comments.service.CommentService
import com.devspace.fairshareapi.expenses.controller.IDEMPOTENCY_KEY
import com.devspace.fairshareapi.expenses.controller.IDEMPOTENT_REPLAYED
import com.devspace.fairshareapi.shared.idempotency.IdempotentResult
import io.swagger.v3.oas.annotations.Operation
import jakarta.validation.Valid
import org.springdoc.core.annotations.ParameterObject
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.web.PageableDefault
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

private const val LIST =
    "Newest first, for every active member of the group. A deleted comment stays as a trace: `text` is null and `deletion` says " +
        "whether its author deleted it or an admin removed it. `sort` is not supported."

private const val ADD =
    "For every active member of the group. An optional `Idempotency-Key` (a UUID) makes a retry add the comment only once. " +
        "It changes nothing about the money, nor the version of an expense. `400 ARCHIVED_GROUP` when the group is archived."

private const val DELETE =
    "Its author or an admin of the group, also when the group is archived. What it said is gone for good; a trace stays in the " +
        "list. Deleting it again is not an error. `404 COMMENT_NOT_FOUND` when there is no such comment here."

/** Comments on an expense or on a payment. */
@RestController
@RequestMapping("/api/v1/groups/{groupId}")
class CommentController(
    private val commentService: CommentService,
) {
    @Operation(description = "$LIST Those of a deleted expense can still be read.")
    @GetMapping("/expenses/{expenseId}/comments")
    fun getExpenseComments(
        @PathVariable groupId: UUID,
        @PathVariable expenseId: UUID,
        @ParameterObject @PageableDefault(size = 20) pageable: Pageable,
    ): Page<CommentDTO> = commentService.getComments(groupId, CommentedOn.EXPENSE, expenseId, pageable)

    @Operation(description = "$ADD `404 EXPENSE_NOT_FOUND` when the expense is deleted.")
    @PostMapping("/expenses/{expenseId}/comments")
    @ResponseStatus(HttpStatus.CREATED)
    fun addExpenseComment(
        @PathVariable groupId: UUID,
        @PathVariable expenseId: UUID,
        @RequestHeader(IDEMPOTENCY_KEY, required = false) idempotencyKey: UUID?,
        @Valid @RequestBody request: CommentRequest,
    ): ResponseEntity<CommentDTO> = created(commentService.addComment(groupId, CommentedOn.EXPENSE, expenseId, request, idempotencyKey))

    @Operation(description = DELETE)
    @DeleteMapping("/expenses/{expenseId}/comments/{commentId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deleteExpenseComment(
        @PathVariable groupId: UUID,
        @PathVariable expenseId: UUID,
        @PathVariable commentId: UUID,
    ) = commentService.deleteComment(groupId, CommentedOn.EXPENSE, expenseId, commentId)

    @Operation(description = LIST)
    @GetMapping("/settlements/{settlementId}/comments")
    fun getSettlementComments(
        @PathVariable groupId: UUID,
        @PathVariable settlementId: UUID,
        @ParameterObject @PageableDefault(size = 20) pageable: Pageable,
    ): Page<CommentDTO> = commentService.getComments(groupId, CommentedOn.SETTLEMENT, settlementId, pageable)

    @Operation(description = "$ADD Whatever the status of the payment.")
    @PostMapping("/settlements/{settlementId}/comments")
    @ResponseStatus(HttpStatus.CREATED)
    fun addSettlementComment(
        @PathVariable groupId: UUID,
        @PathVariable settlementId: UUID,
        @RequestHeader(IDEMPOTENCY_KEY, required = false) idempotencyKey: UUID?,
        @Valid @RequestBody request: CommentRequest,
    ): ResponseEntity<CommentDTO> =
        created(commentService.addComment(groupId, CommentedOn.SETTLEMENT, settlementId, request, idempotencyKey))

    @Operation(description = DELETE)
    @DeleteMapping("/settlements/{settlementId}/comments/{commentId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deleteSettlementComment(
        @PathVariable groupId: UUID,
        @PathVariable settlementId: UUID,
        @PathVariable commentId: UUID,
    ) = commentService.deleteComment(groupId, CommentedOn.SETTLEMENT, settlementId, commentId)

    private fun created(result: IdempotentResult<CommentDTO>): ResponseEntity<CommentDTO> {
        val response = ResponseEntity.status(HttpStatus.CREATED)
        if (result.replayed) response.header(IDEMPOTENT_REPLAYED, "true")
        return response.body(result.body)
    }
}
