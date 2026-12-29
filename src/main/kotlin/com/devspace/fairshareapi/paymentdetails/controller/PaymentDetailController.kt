package com.devspace.fairshareapi.paymentdetails.controller

import com.devspace.fairshareapi.paymentdetails.dto.PaymentDetailDTO
import com.devspace.fairshareapi.paymentdetails.dto.PaymentDetailRequest
import com.devspace.fairshareapi.paymentdetails.service.PaymentDetailService
import io.swagger.v3.oas.annotations.Operation
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
@RequestMapping("/api/v1")
class PaymentDetailController(
    private val paymentDetailService: PaymentDetailService,
) {
    @Operation(description = "Where the caller gets paid, in the order they were added.")
    @GetMapping("/account/payment-details")
    fun getOwnPaymentDetails(): List<PaymentDetailDTO> = paymentDetailService.getOwn()

    @Operation(
        description =
            "Adds a place where the caller gets paid. An account has at most 5 (`PAYMENT_DETAILS_LIMIT_REACHED`). " +
                "The caller gets an email about it, as for changing and removing one; changes within 5 minutes share an email.",
    )
    @PostMapping("/account/payment-details")
    @ResponseStatus(HttpStatus.CREATED)
    fun addPaymentDetail(
        @Valid @RequestBody request: PaymentDetailRequest,
    ): PaymentDetailDTO = paymentDetailService.add(request)

    @Operation(
        description =
            "Replaces one of the caller's. Saving it as it is changes nothing, `changedAt` included. " +
                "`PAYMENT_DETAIL_NOT_FOUND` when it isn't the caller's.",
    )
    @PutMapping("/account/payment-details/{paymentDetailId}")
    fun updatePaymentDetail(
        @PathVariable paymentDetailId: UUID,
        @Valid @RequestBody request: PaymentDetailRequest,
    ): PaymentDetailDTO = paymentDetailService.update(paymentDetailId, request)

    @Operation(description = "Removes one of the caller's. `PAYMENT_DETAIL_NOT_FOUND` when it isn't the caller's.")
    @DeleteMapping("/account/payment-details/{paymentDetailId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun removePaymentDetail(
        @PathVariable paymentDetailId: UUID,
    ) = paymentDetailService.remove(paymentDetailId)

    @Operation(
        description =
            "Where someone else gets paid, for a caller who can pay them: both are active members, the caller's balance " +
                "in the group is below zero and the other person's is above zero. A payment that waits for confirmation " +
                "changes no balance, so it doesn't take this away. In every other case the answer is the same " +
                "`403 ACCESS_DENIED`, whether the person has payment details or not. An empty list means they haven't added any.",
    )
    @GetMapping("/groups/{groupId}/members/{userId}/payment-details")
    fun getMemberPaymentDetails(
        @PathVariable groupId: UUID,
        @PathVariable userId: UUID,
    ): List<PaymentDetailDTO> = paymentDetailService.getForPayment(groupId, userId)
}
