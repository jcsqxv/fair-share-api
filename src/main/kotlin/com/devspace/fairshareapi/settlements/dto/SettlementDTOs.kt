package com.devspace.fairshareapi.settlements.dto

import com.devspace.fairshareapi.expenses.dto.ExpenseRequest
import com.devspace.fairshareapi.settlements.domain.EarlierProof
import com.devspace.fairshareapi.settlements.domain.ProofType
import com.devspace.fairshareapi.settlements.domain.Settlement
import com.devspace.fairshareapi.settlements.domain.SettlementStatus
import com.devspace.fairshareapi.settlements.domain.SettlementStep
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

/** New proof for a disputed payment, as for a new one: a [proofReference], or a photo in a multipart request. */
data class NewProofRequest(
    @field:SingleLine
    @field:Size(max = 200, message = "Payment reference cannot exceed 200 characters.")
    val proofReference: String? = null,
    @field:NoControlCharacters
    @field:Size(max = 500, message = "Note cannot exceed 500 characters.")
    val note: String? = null,
    /** When the payment was made; today if left out. */
    val settledAt: LocalDate? = null,
)

enum class SettlementHistoryType { PROOF, DISPUTE }

@Schema(
    description = "One step of a payment: `PROOF`, sent by its payer, or `DISPUTE`, its recipient's reason. The other's fields are null.",
)
data class SettlementHistoryDTO(
    val type: SettlementHistoryType,
    val person: UserSummaryDTO,
    val at: Instant,
    val proofType: ProofType? = null,
    val proofImageUrl: String? = null,
    val proofReference: String? = null,
    val note: String? = null,
    val settledAt: LocalDate? = null,
    val disputeReason: String? = null,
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
    @field:Schema(description = "The latest reason, if it was ever disputed. It stays when the payment goes on.")
    val disputeReason: String?,
    val settledAt: LocalDate,
    val createdAt: Instant,
    val resolvedAt: Instant?,
    @field:Schema(
        description =
            "Whether it still waits for one of the two people. A disputed payment is closed for good once the payer records " +
                "another one to the same person or has settled up; it stays `DISPUTED`.",
    )
    val open: Boolean,
    @field:Schema(description = "Whether the caller may confirm it, also after disputing it.")
    val canConfirm: Boolean,
    val canDispute: Boolean,
    @field:Schema(
        description =
            "Whether the caller may send new proof for it. That is still refused with `SETTLEMENT_EXCEEDS_BALANCE` when they " +
                "owe less than the amount by now.",
    )
    val canSendProof: Boolean,
    val canCancel: Boolean,
    @field:Schema(description = "How many comments it has, without deleted ones.")
    val commentCount: Long,
    @field:Schema(description = "Whether the caller may comment on it now, whatever its status: not when the group is archived.")
    val canComment: Boolean,
    @field:Schema(description = "Every proof and every reason, oldest first. Null in lists.")
    val history: List<SettlementHistoryDTO>?,
)

/** [may] says what the caller may do with it, and [earlier] is its earlier proofs, or null to leave out the history. */
fun Settlement.toDTO(
    payer: User,
    recipient: User,
    currency: String,
    imageUrls: ImageUrls,
    may: Set<SettlementStep>,
    commentCount: Long,
    canComment: Boolean,
    earlier: List<EarlierProof>?,
): SettlementDTO {
    val from = UserSummaryDTO(payer, imageUrls.avatar(payer))
    val to = UserSummaryDTO(recipient, imageUrls.avatar(recipient))
    return SettlementDTO(
        id = id,
        groupId = groupId,
        payer = from,
        recipient = to,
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
        open = isOpen,
        canConfirm = SettlementStep.CONFIRM in may,
        canDispute = SettlementStep.DISPUTE in may,
        canSendProof = SettlementStep.SEND_PROOF in may,
        canCancel = SettlementStep.CANCEL in may,
        commentCount = commentCount,
        canComment = canComment,
        history = earlier?.let { history(it, from, to, imageUrls) },
    )
}

private fun Settlement.history(
    earlier: List<EarlierProof>,
    payer: UserSummaryDTO,
    recipient: UserSummaryDTO,
    imageUrls: ImageUrls,
): List<SettlementHistoryDTO> {
    fun proof(
        at: Instant,
        type: ProofType,
        key: String?,
        reference: String?,
        note: String?,
        settledAt: LocalDate,
    ) = SettlementHistoryDTO(SettlementHistoryType.PROOF, payer, at, type, imageUrls.presigned(key), reference, note, settledAt)

    fun dispute(
        at: Instant,
        reason: String?,
    ) = SettlementHistoryDTO(SettlementHistoryType.DISPUTE, recipient, at, disputeReason = reason)

    return earlier.flatMap {
        listOf(
            proof(it.sentAt, it.proofType, it.proofKey, it.proofReference, it.note, it.settledAt),
            dispute(it.disputedAt, it.disputeReason),
        )
    } +
        listOfNotNull(
            proof(proofSentAt ?: createdAt, proofType, proofKey, proofReference, note, settledAt),
            disputedAt?.let { dispute(it, disputeReason) },
        )
}
