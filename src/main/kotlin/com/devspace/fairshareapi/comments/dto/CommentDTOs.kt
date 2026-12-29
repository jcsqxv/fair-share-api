package com.devspace.fairshareapi.comments.dto

import com.devspace.fairshareapi.comments.domain.CommentDeletion
import com.devspace.fairshareapi.shared.validation.NoControlCharacters
import com.devspace.fairshareapi.users.dto.UserSummaryDTO
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import java.time.Instant
import java.util.UUID

/** Trimmed before it is checked, so spaces around it don't count. */
class CommentRequest(
    text: String?,
) {
    @field:Schema(description = "Plain text; line breaks are allowed. Spaces around it are removed first.")
    @field:NoControlCharacters
    @field:NotBlank
    @field:Size(max = 500)
    val text: String? = text?.trim()
}

/** A comment, or the trace of a deleted one. */
data class CommentDTO(
    val id: UUID,
    val author: UserSummaryDTO,
    val createdAt: Instant,
    @field:Schema(description = "Null when it was deleted.")
    val text: String?,
    @field:Schema(description = "Null when it wasn't deleted.")
    val deletion: CommentDeletion?,
    @field:Schema(description = "Whether the caller may delete it: their own, or anyone's as an admin of the group.")
    val canDelete: Boolean,
)
