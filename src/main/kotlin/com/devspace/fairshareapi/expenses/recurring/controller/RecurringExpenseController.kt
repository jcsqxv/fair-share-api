package com.devspace.fairshareapi.expenses.recurring.controller

import com.devspace.fairshareapi.expenses.controller.IDEMPOTENCY_KEY
import com.devspace.fairshareapi.expenses.controller.IDEMPOTENT_REPLAYED
import com.devspace.fairshareapi.expenses.recurring.dto.RecurringExpenseDTO
import com.devspace.fairshareapi.expenses.recurring.dto.RecurringExpenseRequest
import com.devspace.fairshareapi.expenses.recurring.service.RecurringExpenseService
import io.swagger.v3.oas.annotations.Operation
import jakarta.validation.Valid
import org.springdoc.core.annotations.ParameterObject
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.domain.Sort
import org.springframework.data.web.PageableDefault
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/**
 * A group's recurring expenses, such as rent: templates from which an expense is created on
 * each due date. Amounts are in minor units of the template's currency. An optional `Idempotency-Key`
 * (a UUID) makes a retried setup return the first result instead of saving a second template.
 */
@RestController
@RequestMapping("/api/v1/groups/{groupId}/recurring-expenses")
class RecurringExpenseController(
    private val recurringExpenseService: RecurringExpenseService,
) {
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun create(
        @PathVariable groupId: UUID,
        @RequestHeader(IDEMPOTENCY_KEY, required = false) idempotencyKey: UUID?,
        @Valid @RequestBody request: RecurringExpenseRequest,
    ): ResponseEntity<RecurringExpenseDTO> {
        val result = recurringExpenseService.create(groupId, request, idempotencyKey)
        val response = ResponseEntity.status(HttpStatus.CREATED)
        if (result.replayed) response.header(IDEMPOTENT_REPLAYED, "true")
        return response.body(result.body)
    }

    /** The group's templates, newest first; `page` and `size` (default 20, at most 100). */
    @GetMapping
    fun list(
        @PathVariable groupId: UUID,
        @ParameterObject
        @PageableDefault(size = 20, sort = ["createdAt"], direction = Sort.Direction.DESC)
        pageable: Pageable,
    ): Page<RecurringExpenseDTO> = recurringExpenseService.list(groupId, pageable)

    @GetMapping("/{id}")
    fun get(
        @PathVariable groupId: UUID,
        @PathVariable id: UUID,
    ): RecurringExpenseDTO = recurringExpenseService.get(groupId, id)

    /** Replaces the template; only expenses created from now on change. Its creator or an admin. */
    @Operation(
        description =
            "Replaces the whole template. With the `version` the edit was made on, `409 EDIT_CONFLICT` when it has " +
                "changed since, unless what is stored is already the same as the request, as after a retry.",
    )
    @PutMapping("/{id}")
    fun update(
        @PathVariable groupId: UUID,
        @PathVariable id: UUID,
        @Valid @RequestBody request: RecurringExpenseRequest,
    ): RecurringExpenseDTO = recurringExpenseService.update(groupId, id, request)

    @PostMapping("/{id}/pause")
    fun pause(
        @PathVariable groupId: UUID,
        @PathVariable id: UUID,
    ): RecurringExpenseDTO = recurringExpenseService.pause(groupId, id)

    /** Starts again from the next due date on or after today; paused periods are skipped. */
    @PostMapping("/{id}/resume")
    fun resume(
        @PathVariable groupId: UUID,
        @PathVariable id: UUID,
    ): RecurringExpenseDTO = recurringExpenseService.resume(groupId, id)

    /** Ends the template for good; it is kept, since its expenses link to it. */
    @PostMapping("/{id}/end")
    fun end(
        @PathVariable groupId: UUID,
        @PathVariable id: UUID,
    ): RecurringExpenseDTO = recurringExpenseService.end(groupId, id)
}
