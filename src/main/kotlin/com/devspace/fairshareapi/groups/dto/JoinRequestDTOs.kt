package com.devspace.fairshareapi.groups.dto

import com.devspace.fairshareapi.groups.domain.JoinRequestStatus
import com.devspace.fairshareapi.users.dto.UserSummaryDTO
import java.time.Instant
import java.util.UUID

data class JoinRequestDTO(
    val id: UUID,
    val groupId: UUID,
    val groupName: String,
    val user: UserSummaryDTO,
    val status: JoinRequestStatus,
    val createdAt: Instant,
    val decidedAt: Instant?,
)

/** What using an invite link did: joined at once, or asked the group's admins (FS-053). */
sealed interface JoinResult {
    data class Joined(
        val group: GroupDetailDTO,
    ) : JoinResult

    data class Requested(
        val request: JoinRequestDTO,
    ) : JoinResult
}
