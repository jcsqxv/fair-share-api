package com.devspace.fairshareapi.groups.dto

import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.groups.domain.GroupMember
import com.devspace.fairshareapi.groups.domain.GroupStatus
import com.devspace.fairshareapi.groups.domain.MemberRole
import com.devspace.fairshareapi.groups.domain.MemberStatus
import com.devspace.fairshareapi.shared.SearchPattern
import com.devspace.fairshareapi.shared.openapi.MINOR_UNITS
import com.devspace.fairshareapi.shared.storage.ImageUrls
import com.devspace.fairshareapi.shared.validation.NoControlCharacters
import com.devspace.fairshareapi.shared.validation.SingleLine
import com.devspace.fairshareapi.users.dto.UserSummaryDTO
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.Future
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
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
    @field:Schema(description = "Everyone in the group, now or before: the same entries as `GET /groups/{groupId}/members`.")
    val members: List<GroupMemberDTO>,
    @field:Schema(description = "The most people in a group. Null means no limit.")
    val memberLimit: Int? = null,
)

/** [members] is everyone in the group, as the member list orders them. */
fun Group.toDetailDTO(
    members: List<GroupMember>,
    callerId: UUID,
    imageUrls: ImageUrls,
    memberLimit: Int?,
) = GroupDetailDTO(
    id = this.id,
    name = this.name,
    description = this.description,
    currency = this.currency,
    status = this.status,
    endDate = this.endDate,
    activeMembers = members.filter { it.status == MemberStatus.ACTIVE }.map { it.toDTO(imageUrls) },
    createdBy = UserSummaryDTO(this.createdBy, imageUrls.avatar(this.createdBy)),
    createdAt = this.createdAt,
    updatedAt = this.updatedAt,
    joinApprovalRequired = this.joinApprovalRequired,
    members = members.map { it.toListDTO(imageUrls, callerId) },
    memberLimit = memberLimit,
)

/** Filters for the caller's groups; they combine, and one left out doesn't filter. */
data class GroupFilterRequest(
    @field:Parameter(
        description =
            "Any part of the group's name, its description or the name of another active member, in any case. " +
                "Empty means no search.",
    )
    @field:SingleLine
    @field:Size(max = SearchPattern.MAX_LENGTH, message = "A search can't be longer than 100 characters.")
    val q: String? = null,
    @field:Parameter(description = "How the caller stands in the group. Repeat it for groups that match any of the values.")
    val balance: List<GroupBalance>? = null,
    val status: GroupStatus? = null,
)

@Schema(description = "`OWED`: the caller is owed money. `OWING`: they owe money. `SQUARE`: neither.")
enum class GroupBalance {
    OWED,
    OWING,
    SQUARE,
    ;

    companion object {
        fun of(yourBalance: Long) =
            when {
                yourBalance > 0 -> OWED
                yourBalance < 0 -> OWING
                else -> SQUARE
            }
    }
}

/**
 * One group in the caller's list. [yourBalance] is the caller's net balance in minor units of [currency]:
 * positive when they are owed, negative when they owe. [lastActivityAt] is the latest change to the group,
 * its expenses, its settlements or its members, and unless `sort` says otherwise the list is ordered by it, most
 * recent first.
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
    @field:Schema(
        description =
            "Only in `GET /groups/{groupId}/members` and a group's `members`, and only of an active member who shows it to the group. " +
                "Otherwise null, " +
                "to admins as well, whether the person has a number or not.",
    )
    val phoneNumber: String? = null,
    @field:Schema(
        description =
            "Only in `GET /groups/{groupId}/members` and a group's `members`, and only for the caller's own entry: whether they " +
                "show their phone number to the group. Null for everyone else.",
    )
    val phoneNumberShown: Boolean? = null,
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

/**
 * An entry of the group's member list, also sent as the group's `members`: the only places where others see a phone
 * number. Everything else uses [toDTO], which never has one.
 */
fun GroupMember.toListDTO(
    imageUrls: ImageUrls,
    callerId: UUID,
) = toDTO(imageUrls).copy(
    phoneNumber = this.user.phoneNumber.takeIf { this.phoneNumberShown && this.status == MemberStatus.ACTIVE },
    phoneNumberShown = this.phoneNumberShown.takeIf { this.user.id == callerId },
)

data class ShowPhoneNumberRequest(
    @field:NotNull
    val shown: Boolean?,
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
