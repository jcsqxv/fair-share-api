package com.devspace.fairshareapi.groups.dto

import com.devspace.fairshareapi.groups.domain.InviteCodeDuration
import com.devspace.fairshareapi.users.dto.UserSummaryDTO
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import java.time.Instant
import java.util.UUID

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

/**
 * What an invite link shows before joining. [approvalRequired] is whether an admin must let the caller in,
 * [groupFull] whether the group has no room for anyone new, and [groupId] is only there when they are already a member.
 */
data class InvitePreviewDTO(
    val groupName: String,
    val memberCount: Int,
    val approvalRequired: Boolean,
    val groupFull: Boolean,
    val groupId: UUID?,
)

data class InviteDurationRequest(
    @field:NotNull(message = "Duration is required.")
    var duration: InviteCodeDuration?,
)

data class JoinGroupRequest(
    @field:NotBlank(message = "Invite code is required.")
    val code: String,
)
