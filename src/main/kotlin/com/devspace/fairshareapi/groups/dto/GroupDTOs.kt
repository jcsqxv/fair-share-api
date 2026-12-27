package com.devspace.fairshareapi.groups.dto

import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.groups.domain.GroupMember
import com.devspace.fairshareapi.groups.domain.GroupStatus
import com.devspace.fairshareapi.groups.domain.MemberRole
import com.devspace.fairshareapi.groups.domain.MemberStatus
import com.devspace.fairshareapi.shared.openapi.MINOR_UNITS
import com.devspace.fairshareapi.shared.storage.ImageUrls
import com.devspace.fairshareapi.shared.validation.NoControlCharacters
import com.devspace.fairshareapi.shared.validation.SingleLine
import com.devspace.fairshareapi.users.dto.UserSummaryDTO
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.Future
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

data class GroupDetailDTO(
    val id: UUID,
    val name: String,
    val description: String?,
    val currency: String,
    val status: GroupStatus,
    val endDate: LocalDate?,
    val activeMembers: List<GroupMemberDTO>,
    val createdBy: UserSummaryDTO,
    val createdAt: Instant,
    val updatedAt: Instant,
    val joinApprovalRequired: Boolean = false,
)

fun Group.toDetailDTO(
    activeMembers: List<GroupMember>,
    imageUrls: ImageUrls,
) = GroupDetailDTO(
    id = this.id,
    name = this.name,
    description = this.description,
    currency = this.currency,
    status = this.status,
    endDate = this.endDate,
    activeMembers = activeMembers.map { it.toDTO(imageUrls) },
    createdBy = UserSummaryDTO(this.createdBy, imageUrls.avatar(this.createdBy)),
    createdAt = this.createdAt,
    updatedAt = this.updatedAt,
    joinApprovalRequired = this.joinApprovalRequired,
)

/**
 * One group in the caller's list. [yourBalance] is the caller's net balance in minor units of [currency]:
 * positive when they are owed, negative when they owe. [lastActivityAt] is the latest change to the group,
 * its expenses, its settlements or its members, and the list is ordered by it, most recent first.
 */
data class GroupSummaryDTO(
    val id: UUID,
    val name: String,
    val description: String?,
    val currency: String,
    val status: GroupStatus,
    val activeMembers: Long,
    @field:Schema(description = MINOR_UNITS)
    val yourBalance: Long,
    val createdBy: UserSummaryDTO,
    val createdAt: Instant,
    val lastActivityAt: Instant,
)

data class GroupMemberDTO(
    val userId: UUID,
    val displayName: String,
    val avatarUrl: String?,
    val role: MemberRole,
    @field:Schema(
        description =
            "`ACTIVE`: in the group now. `LEFT`: left the group, or deleted their account. " +
                "`REMOVED`: removed by an admin, and needs an admin's approval to come back. `INVITED`: not used at present.",
    )
    val status: MemberStatus,
    val joinedAt: Instant,
)

fun GroupMember.toDTO(imageUrls: ImageUrls) =
    GroupMemberDTO(
        userId = this.user.id,
        displayName = this.user.displayName,
        avatarUrl = imageUrls.avatar(this.user),
        role = this.role,
        status = this.status,
        joinedAt = this.joinedAt,
    )

data class CreateGroupRequest(
    @field:NotBlank(message = "Group name is required.")
    @field:SingleLine
    @field:Size(min = 1, max = 80, message = "Group name must be between 1 and 80 characters.")
    val name: String,
    @field:NoControlCharacters
    @field:Size(max = 300, message = "Description cannot exceed 300 characters.")
    val description: String?,
    @field:NotBlank(message = "Currency is required.")
    @field:Size(min = 3, max = 3, message = "Currency must be a 3-letter code.")
    val currency: String,
    @field:Future(message = "End date must be in the future.")
    val endDate: LocalDate?,
)

data class UpdateGroupRequest(
    @field:SingleLine
    @field:Size(min = 1, max = 80, message = "Group name must be between 1 and 80 characters.")
    val name: String?,
    @field:NoControlCharacters
    @field:Size(max = 300, message = "Description cannot exceed 300 characters.")
    val description: String?,
    @field:Future(message = "End date must be in the future.")
    val endDate: LocalDate?,
    // Whether an admin must approve each newcomer
    val joinApprovalRequired: Boolean? = null,
)

data class UpdateMemberRoleRequest(
    val role: MemberRole,
)
