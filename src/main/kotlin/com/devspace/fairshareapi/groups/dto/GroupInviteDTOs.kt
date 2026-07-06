package com.devspace.fairshareapi.groups.dto

import com.devspace.fairshareapi.groups.domain.InviteCodeDuration
import com.devspace.fairshareapi.users.dto.UserSummaryDTO
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import java.time.Instant

data class GroupInviteDTO(
    val links: List<GroupInviteEntryDTO>,
)

data class GroupInviteEntryDTO(
    val duration: InviteCodeDuration,
    val url: String,
    val expiresAt: Instant,
    val useCount: Int,
    val active: Boolean,
    val effectivelyActive: Boolean,
    val createdBy: UserSummaryDTO,
    val createdAt: Instant,
)

data class InviteDurationRequest(
    @field:NotNull(message = "Duration is required.")
    var duration: InviteCodeDuration?,
)

data class JoinGroupRequest(
    @field:NotBlank(message = "Invite code is required.")
    val code: String,
)
