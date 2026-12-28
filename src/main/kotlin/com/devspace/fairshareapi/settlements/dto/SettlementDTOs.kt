package com.devspace.fairshareapi.settlements.dto

import com.devspace.fairshareapi.expenses.dto.ExpenseRequest
import com.devspace.fairshareapi.settlements.domain.ProofType
import com.devspace.fairshareapi.settlements.domain.Settlement
import com.devspace.fairshareapi.settlements.domain.SettlementStatus
import com.devspace.fairshareapi.shared.SearchPattern
import com.devspace.fairshareapi.shared.openapi.MINOR_UNITS
import com.devspace.fairshareapi.shared.storage.ImageUrls
import com.devspace.fairshareapi.shared.validation.NoControlCharacters
import com.devspace.fairshareapi.shared.validation.SingleLine
import com.devspace.fairshareapi.users.domain.User
import com.devspace.fairshareapi.users.dto.UserSummaryDTO
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Size
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** Filters for the settlement list: any of [status] (all when empty), [userId] as payer or recipient, and a search. */
data class SettlementFilterRequest(
    val status: List<SettlementStatus>? = null,
    val userId: UUID? = null,
    @field:Parameter(
        description =
            "Any part of the payer's or recipient's name, the note or the payment reference, in any case. " +
                "Empty means no search.",
    )
    @field:SingleLine
    @field:Size(max = SearchPattern.MAX_LENGTH, message = "A search can't be longer than 100 characters.")
    val q: String? = null,
)

/** Why the recipient disputes a settlement; told to the payer and kept on the settlement. */
data class DisputeRequest(
    @field:NoControlCharacters
    @field:NotBlank
    @field:Size(max = 500)
    val reason: String?,
)

/**
 * A payment from the caller to [recipientId]. [amount] is in minor units of the group's currency (a
 * settlement has no currency of its own). Proof is required: [proofReference] for a payment reference,
 * or, in a multipart request, a photo of the payment and no reference.
 */
data class SettlementRequest(
    @field:NotNull(message = "Recipient is required.")
    val recipientId: UUID,
    @field:Min(value = 1, message = "Amount must be greater than 0.")
    @field:Max(value = ExpenseRequest.MAX_AMOUNT, message = "Amount cannot exceed 1,000,000,000,000 minor units.")
    @field:Schema(description = MINOR_UNITS)
    val amount: Long,
    @field:SingleLine
    @field:Size(max = 200, message = "Payment reference cannot exceed 200 characters.")
    val proofReference: String? = null,
    @field:NoControlCharacters
    @field:Size(max = 500, message = "Note cannot exceed 500 characters.")
    val note: String? = null,
    /** When the payment was made; today if left out. */
    val settledAt: LocalDate? = null,
)

/** A settlement; [amount] is in minor units of [currency], and [proofImageUrl] is a fresh presigned link. */
data class SettlementDTO(
    val id: UUID,
    val groupId: UUID,
    val payer: UserSummaryDTO,
    val recipient: UserSummaryDTO,
    @field:Schema(description = MINOR_UNITS)
    val amount: Long,
    val currency: String,
    val status: SettlementStatus,
    val proofType: ProofType,
    val proofImageUrl: String?,
    val proofReference: String?,
    val note: String?,
    val disputeReason: String?,
    val settledAt: LocalDate,
    val createdAt: Instant,
    val resolvedAt: Instant?,
)

fun Settlement.toDTO(
    payer: User,
    recipient: User,
    currency: String,
    imageUrls: ImageUrls,
) = SettlementDTO(
    id = id,
    groupId = groupId,
    payer = UserSummaryDTO(payer, imageUrls.avatar(payer)),
    recipient = UserSummaryDTO(recipient, imageUrls.avatar(recipient)),
    amount = amount,
    currency = currency,
    status = status,
    proofType = proofType,
    proofImageUrl = imageUrls.presigned(proofKey),
    proofReference = proofReference,
    note = note,
    disputeReason = disputeReason,
    settledAt = settledAt,
    createdAt = createdAt,
    resolvedAt = resolvedAt,
)
