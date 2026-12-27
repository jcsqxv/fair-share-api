package com.devspace.fairshareapi.expenses.controller

import com.devspace.fairshareapi.expenses.dto.ExpenseDetailDTO
import com.devspace.fairshareapi.expenses.dto.ExpenseFilterRequest
import com.devspace.fairshareapi.expenses.dto.ExpenseRequest
import com.devspace.fairshareapi.expenses.dto.ExpenseSummaryDTO
import com.devspace.fairshareapi.expenses.service.ExpenseService
import com.devspace.fairshareapi.expenses.service.PayerProofService
import com.devspace.fairshareapi.expenses.service.ReceiptService
import io.swagger.v3.oas.annotations.Operation
import jakarta.validation.Valid
import org.springdoc.core.annotations.ParameterObject
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.domain.Sort
import org.springframework.data.web.PageableDefault
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestPart
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile
import java.util.UUID

@RestController
@RequestMapping("/api/v1/groups/{groupId}/expenses")
class ExpenseController(
    private val expenseService: ExpenseService,
    private val receiptService: ReceiptService,
    private val payerProofService: PayerProofService,
) {
    /** An optional `Idempotency-Key` (a UUID) makes a retry return the first result instead of saving again. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun createExpense(
        @PathVariable groupId: UUID,
        @RequestHeader(IDEMPOTENCY_KEY, required = false) idempotencyKey: UUID?,
        @Valid @RequestBody request: ExpenseRequest,
    ): ResponseEntity<ExpenseDetailDTO> {
        val result = expenseService.createExpense(groupId, request, idempotencyKey)
        val response = ResponseEntity.status(HttpStatus.CREATED)
        if (result.replayed) response.header(IDEMPOTENT_REPLAYED, "true")
        return response.body(result.body)
    }

    @GetMapping("/{expenseId}")
    fun getExpense(
        @PathVariable groupId: UUID,
        @PathVariable expenseId: UUID,
    ): ExpenseDetailDTO = expenseService.getExpense(groupId, expenseId)

    /** Replaces the whole expense; the body is the same as for adding one. */
    @PutMapping("/{expenseId}")
    fun updateExpense(
        @PathVariable groupId: UUID,
        @PathVariable expenseId: UUID,
        @Valid @RequestBody request: ExpenseRequest,
    ): ExpenseDetailDTO = expenseService.updateExpense(groupId, expenseId, request)

    @DeleteMapping("/{expenseId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deleteExpense(
        @PathVariable groupId: UUID,
        @PathVariable expenseId: UUID,
    ) = expenseService.deleteExpense(groupId, expenseId)

    /** Brings a deleted expense back as it was. One that isn't deleted is answered as it is. */
    @Operation(
        description =
            "Brings a deleted expense back as it was, with the exchange rate it had. Allowed to whoever may delete it. " +
                "One that isn't deleted is answered as it is. `400 FORMER_MEMBER_BALANCE` when someone who has left " +
                "the group would have a balance again; the message has their names.",
    )
    @PostMapping("/{expenseId}/restore")
    fun restoreExpense(
        @PathVariable groupId: UUID,
        @PathVariable expenseId: UUID,
    ): ExpenseDetailDTO = expenseService.restoreExpense(groupId, expenseId)

    /** A JPEG, PNG or WebP of up to 5 MB, sent as the multipart part `file`; replaces any receipt already attached. */
    @PostMapping("/{expenseId}/receipt", consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    fun attachReceipt(
        @PathVariable groupId: UUID,
        @PathVariable expenseId: UUID,
        @RequestPart file: MultipartFile,
    ): ExpenseDetailDTO = receiptService.attachReceipt(groupId, expenseId, file)

    @DeleteMapping("/{expenseId}/receipt")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun removeReceipt(
        @PathVariable groupId: UUID,
        @PathVariable expenseId: UUID,
    ) = receiptService.removeReceipt(groupId, expenseId)

    /**
     * A payer's optional proof of what they paid, a JPEG, PNG or WebP of up to 5 MB sent as the multipart
     * part `file`; replaces any proof they already attached. Only that payer or an admin.
     */
    @PostMapping("/{expenseId}/payers/{userId}/proof", consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    fun attachPayerProof(
        @PathVariable groupId: UUID,
        @PathVariable expenseId: UUID,
        @PathVariable userId: UUID,
        @RequestPart file: MultipartFile,
    ): ExpenseDetailDTO = payerProofService.attachProof(groupId, expenseId, userId, file)

    @DeleteMapping("/{expenseId}/payers/{userId}/proof")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun removePayerProof(
        @PathVariable groupId: UUID,
        @PathVariable expenseId: UUID,
        @PathVariable userId: UUID,
    ) = payerProofService.removeProof(groupId, expenseId, userId)

    @GetMapping
    fun getExpenses(
        @PathVariable groupId: UUID,
        @Valid @ParameterObject @ModelAttribute filter: ExpenseFilterRequest,
        @ParameterObject
        @PageableDefault(size = 20, sort = ["expenseDate"], direction = Sort.Direction.DESC)
        pageable: Pageable,
    ): Page<ExpenseSummaryDTO> = expenseService.getExpenses(groupId, filter, pageable)

    /** The categories the group's expenses use, each once whatever its case, in alphabetical order. */
    @GetMapping("/categories")
    fun getCategories(
        @PathVariable groupId: UUID,
    ): List<String> = expenseService.getCategories(groupId)
}

const val IDEMPOTENCY_KEY = "Idempotency-Key"

/** Set on a response replayed from an earlier request with the same Idempotency-Key. */
const val IDEMPOTENT_REPLAYED = "Idempotent-Replayed"
