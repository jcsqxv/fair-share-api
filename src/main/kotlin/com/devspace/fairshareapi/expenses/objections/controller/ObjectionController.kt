package com.devspace.fairshareapi.expenses.objections.controller

import com.devspace.fairshareapi.expenses.controller.IDEMPOTENT_REPLAYED
import com.devspace.fairshareapi.expenses.dto.ExpenseDetailDTO
import com.devspace.fairshareapi.expenses.objections.dto.ObjectionAnswerRequest
import com.devspace.fairshareapi.expenses.objections.dto.ObjectionRequest
import com.devspace.fairshareapi.expenses.objections.service.ObjectionService
import io.swagger.v3.oas.annotations.Operation
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** Objections to an expense. Every answer is the expense's details, which also say what the caller may do next. */
@RestController
@RequestMapping("/api/v1/groups/{groupId}/expenses/{expenseId}/objections")
class ObjectionController(
    private val objectionService: ObjectionService,
) {
    @Operation(
        description =
            "Says that the expense isn't right, with a reason. Allowed while `canObject` is true: to someone who shares in " +
                "it or paid it, but not to whoever added it. Their share is then on hold, and what the payers are owed for " +
                "it; when they are one of the payers, the whole expense is. `409 EDIT_CONFLICT` when the expense isn't at " +
                "`version` any more. `400 ALREADY_SETTLED_UP` when the person has settled up since it was added or last " +
                "changed for them. `400 FORMER_MEMBER_BALANCE` when someone who has left the group would have a balance " +
                "again. Repeating a request objects only once.",
    )
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun objectTo(
        @PathVariable groupId: UUID,
        @PathVariable expenseId: UUID,
        @Valid @RequestBody request: ObjectionRequest,
    ): ResponseEntity<ExpenseDetailDTO> {
        val result = objectionService.objectTo(groupId, expenseId, request)
        val response = ResponseEntity.status(HttpStatus.CREATED)
        if (result.replayed) response.header(IDEMPOTENT_REPLAYED, "true")
        return response.body(result.body)
    }

    @Operation(
        description =
            "Answers someone's objection: whoever added the expense or anyone else who paid it, once for each objection. " +
                "It stays on hold. `400 INVALID_STATE_TRANSITION` when it was already answered or has ended.",
    )
    @PostMapping("/{objectionId}/answer")
    fun answer(
        @PathVariable groupId: UUID,
        @PathVariable expenseId: UUID,
        @PathVariable objectionId: UUID,
        @Valid @RequestBody request: ObjectionAnswerRequest,
    ): ExpenseDetailDTO = objectionService.answer(groupId, expenseId, objectionId, request)

    @Operation(
        description =
            "The person who objected says that the expense is right after all, at any time. Their objection ends, and they " +
                "can't object again until the expense changes for them.",
    )
    @PostMapping("/{objectionId}/accept")
    fun accept(
        @PathVariable groupId: UUID,
        @PathVariable expenseId: UUID,
        @PathVariable objectionId: UUID,
    ): ExpenseDetailDTO = objectionService.accept(groupId, expenseId, objectionId)

    @Operation(
        description =
            "The person who objected says, after an answer, that it still isn't right. It stays on hold. " +
                "`400 INVALID_STATE_TRANSITION` when nobody has answered yet or it has ended.",
    )
    @PostMapping("/{objectionId}/insist")
    fun insist(
        @PathVariable groupId: UUID,
        @PathVariable expenseId: UUID,
        @PathVariable objectionId: UUID,
    ): ExpenseDetailDTO = objectionService.insist(groupId, expenseId, objectionId)
}
