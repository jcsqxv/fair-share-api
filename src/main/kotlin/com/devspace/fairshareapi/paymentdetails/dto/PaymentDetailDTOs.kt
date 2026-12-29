package com.devspace.fairshareapi.paymentdetails.dto

import com.devspace.fairshareapi.paymentdetails.domain.PaymentDetail
import com.devspace.fairshareapi.paymentdetails.domain.PaymentDetailKind
import com.devspace.fairshareapi.shared.validation.SingleLine
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import java.time.Duration
import java.time.Instant
import java.util.UUID

data class PaymentDetailDTO(
    val id: UUID,
    val kind: PaymentDetailKind,
    val service: String,
    val number: String,
    val accountName: String,
    @field:Schema(description = "When it was added or last changed. Saving it without a change doesn't count.")
    val changedAt: Instant,
    @field:Schema(
        description =
            "True for 7 days after it was added or changed. Whoever has to pay should then check with the person first, " +
                "as someone who takes over an account would put in their own number.",
    )
    val changedRecently: Boolean,
) {
    // The number and the name on the account stay out of whatever prints this
    override fun toString() = "PaymentDetailDTO(id=$id)"
}

fun PaymentDetail.toDTO(now: Instant) =
    PaymentDetailDTO(
        id = id,
        kind = kind,
        service = service,
        number = number,
        accountName = accountName,
        changedAt = changedAt,
        changedRecently = changedAt.isAfter(now.minus(RECENTLY)),
    )

private val RECENTLY: Duration = Duration.ofDays(7)

data class PaymentDetailRequest(
    val kind: PaymentDetailKind,
    @field:Schema(description = "The mobile money service or the bank.", example = "MTN MoMo")
    @field:NotBlank(message = "The service or bank is required.")
    @field:SingleLine
    @field:Size(max = 40, message = "The service or bank can't be longer than 40 characters.")
    val service: String,
    @field:Schema(description = "The phone or account number to pay to. Never a card number.")
    @field:NotBlank(message = "The number is required.")
    @field:Size(max = 34, message = "The number can't be longer than 34 characters.")
    @field:Pattern(regexp = "[A-Za-z0-9 +-]*", message = "The number can only have letters, digits, spaces, hyphens and +.")
    val number: String,
    @field:Schema(description = "The name the account is in.")
    @field:NotBlank(message = "The name on the account is required.")
    @field:SingleLine
    @field:Size(max = 80, message = "The name on the account can't be longer than 80 characters.")
    val accountName: String,
) {
    override fun toString() = "PaymentDetailRequest(kind=$kind)"
}
