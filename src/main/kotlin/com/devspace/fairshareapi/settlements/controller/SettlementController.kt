package com.devspace.fairshareapi.settlements.controller

import com.devspace.fairshareapi.expenses.controller.IDEMPOTENCY_KEY
import com.devspace.fairshareapi.expenses.controller.IDEMPOTENT_REPLAYED
import com.devspace.fairshareapi.settlements.dto.DisputeRequest
import com.devspace.fairshareapi.settlements.dto.NewProofRequest
import com.devspace.fairshareapi.settlements.dto.SettlementDTO
import com.devspace.fairshareapi.settlements.dto.SettlementFilterRequest
import com.devspace.fairshareapi.settlements.dto.SettlementRequest
import com.devspace.fairshareapi.settlements.service.SettlementService
import com.devspace.fairshareapi.shared.idempotency.IdempotentResult
import jakarta.validation.Valid
import org.springdoc.core.annotations.ParameterObject
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.domain.Sort
import org.springframework.data.web.PageableDefault
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestPart
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile
import java.util.UUID

/**
 * Settlements in a group. Amounts are in minor units of the group's currency. Proof is
 * mandatory: send JSON with a `proofReference`, or a multipart request with the JSON as part `settlement`
 * and a JPEG, PNG or WebP photo of up to 5 MB as part `proof`. An optional `Idempotency-Key` (a UUID)
 * makes a retry return the first result instead of saving again.
 */
@RestController
@RequestMapping("/api/v1/groups/{groupId}/settlements")
class SettlementController(
    private val settlementService: SettlementService,
) {
    @PostMapping(consumes = [MediaType.APPLICATION_JSON_VALUE])
    @ResponseStatus(HttpStatus.CREATED)
    fun initiateWithReference(
        @PathVariable groupId: UUID,
        @RequestHeader(IDEMPOTENCY_KEY, required = false) idempotencyKey: UUID?,
        @Valid @RequestBody request: SettlementRequest,
    ): ResponseEntity<SettlementDTO> = created(settlementService.initiateWithReference(groupId, request, idempotencyKey))

    @PostMapping(consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    @ResponseStatus(HttpStatus.CREATED)
    fun initiateWithPhoto(
        @PathVariable groupId: UUID,
        @RequestHeader(IDEMPOTENCY_KEY, required = false) idempotencyKey: UUID?,
        @Valid @RequestPart("settlement") request: SettlementRequest,
        @RequestPart("proof") proof: MultipartFile,
    ): ResponseEntity<SettlementDTO> = created(settlementService.initiateWithPhoto(groupId, request, proof, idempotencyKey))

    /**
     * The group's settlements, newest first. Filter by `status` (repeatable) and by `userId` as
     * payer or recipient; `page` and `size` (default 20, at most 100); `sort` by `createdAt`, `settledAt`
     * or `amount`.
     */
    @GetMapping
    fun getSettlements(
        @PathVariable groupId: UUID,
        @Valid @ParameterObject @ModelAttribute filter: SettlementFilterRequest,
        @ParameterObject
        @PageableDefault(size = 20, sort = ["createdAt"], direction = Sort.Direction.DESC)
        pageable: Pageable,
    ): Page<SettlementDTO> = settlementService.getSettlements(groupId, filter, pageable)

    /** One settlement, for any active member. */
    @GetMapping("/{settlementId}")
    fun getSettlement(
        @PathVariable groupId: UUID,
        @PathVariable settlementId: UUID,
    ): SettlementDTO = settlementService.getSettlement(groupId, settlementId)

    /**
     * The payer sends new proof for a disputed settlement, which then waits for the recipient again. The amount and
     * the people stay. The note and the date are replaced too: left out, there is no note and the date is today.
     */
    @PostMapping("/{settlementId}/proof", consumes = [MediaType.APPLICATION_JSON_VALUE])
    fun sendReference(
        @PathVariable groupId: UUID,
        @PathVariable settlementId: UUID,
        @RequestHeader(IDEMPOTENCY_KEY, required = false) idempotencyKey: UUID?,
        @Valid @RequestBody request: NewProofRequest,
    ): ResponseEntity<SettlementDTO> = ok(settlementService.sendReference(groupId, settlementId, request, idempotencyKey))

    @PostMapping("/{settlementId}/proof", consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    fun sendPhoto(
        @PathVariable groupId: UUID,
        @PathVariable settlementId: UUID,
        @RequestHeader(IDEMPOTENCY_KEY, required = false) idempotencyKey: UUID?,
        @Valid @RequestPart("settlement") request: NewProofRequest,
        @RequestPart("proof") proof: MultipartFile,
    ): ResponseEntity<SettlementDTO> = ok(settlementService.sendPhoto(groupId, settlementId, request, proof, idempotencyKey))

    /** The recipient confirms a pending or disputed settlement; from then on it counts in the balances. */
    @PostMapping("/{settlementId}/confirm")
    fun confirm(
        @PathVariable groupId: UUID,
        @PathVariable settlementId: UUID,
    ): SettlementDTO = settlementService.confirm(groupId, settlementId)

    /** The recipient disputes a pending settlement, with a reason of up to 500 characters. */
    @PostMapping("/{settlementId}/dispute")
    fun dispute(
        @PathVariable groupId: UUID,
        @PathVariable settlementId: UUID,
        @Valid @RequestBody request: DisputeRequest,
    ): SettlementDTO = settlementService.dispute(groupId, settlementId, request)

    /** The payer cancels their own pending or disputed settlement. */
    @PostMapping("/{settlementId}/cancel")
    fun cancel(
        @PathVariable groupId: UUID,
        @PathVariable settlementId: UUID,
    ): SettlementDTO = settlementService.cancel(groupId, settlementId)

    private fun created(result: IdempotentResult<SettlementDTO>) = respond(HttpStatus.CREATED, result)

    private fun ok(result: IdempotentResult<SettlementDTO>) = respond(HttpStatus.OK, result)

    private fun respond(
        status: HttpStatus,
        result: IdempotentResult<SettlementDTO>,
    ): ResponseEntity<SettlementDTO> {
        val response = ResponseEntity.status(status)
        if (result.replayed) response.header(IDEMPOTENT_REPLAYED, "true")
        return response.body(result.body)
    }
}
