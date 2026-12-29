package com.devspace.fairshareapi.expenses.objections.dto

import com.devspace.fairshareapi.expenses.objections.domain.ObjectionStatus
import com.devspace.fairshareapi.shared.validation.NoControlCharacters
import com.devspace.fairshareapi.users.dto.UserSummaryDTO
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Size
import java.time.Instant
import java.util.UUID

/** Why the expense isn't right, told to whoever added it and its payers and shown to the group. */
data class ObjectionRequest(
    @field:NoControlCharacters
    @field:NotBlank
    @field:Size(max = 500)
    val reason: String?,
    @field:NotNull
    @field:Schema(
        description = "The version of the expense the person saw. When it isn't the current one, `409 EDIT_CONFLICT`.",
    )
    val version: Long?,
)

data class ObjectionAnswerRequest(
    @field:NoControlCharacters
    @field:NotBlank
    @field:Size(max = 500)
    val answer: String?,
)

/** Someone's objection to an expense. The last three fields say what the caller may do with it now. */
data class ExpenseObjectionDTO(
    val id: UUID,
    @field:Schema(description = "Who objected.")
    val person: UserSummaryDTO,
    val reason: String,
    val createdAt: Instant,
    val status: ObjectionStatus,
    val answer: String?,
    val answeredBy: UserSummaryDTO?,
    val answeredAt: Instant?,
    @field:Schema(description = "When they said, after the answer, that it still isn't right.")
    val insistedAt: Instant?,
    val endedAt: Instant?,
    val canAnswer: Boolean,
    @field:Schema(description = "Whether the caller may say that the expense is right after all.")
    val canAccept: Boolean,
    @field:Schema(description = "Whether the caller may say that it still isn't right.")
    val canInsist: Boolean,
)
