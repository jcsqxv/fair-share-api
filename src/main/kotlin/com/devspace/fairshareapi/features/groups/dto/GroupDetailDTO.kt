package com.devspace.fairshareapi.features.groups.dto

import com.devspace.fairshareapi.features.account.domain.User
import com.devspace.fairshareapi.features.account.dto.UserSummaryDTO
import com.devspace.fairshareapi.features.balances.dto.BalanceSummaryDTO
import com.devspace.fairshareapi.features.groups.domain.Group
import com.devspace.fairshareapi.features.groups.domain.GroupMember
import com.devspace.fairshareapi.features.groups.domain.GroupStatus
import java.time.Instant
import java.time.LocalDate
import java.util.*

data class GroupDetailDTO(
    val id: UUID,
    val name: String,
    val description: String?,
    val currency: String,
    val status: GroupStatus,
    val endDate: LocalDate?,
    val inviteCode: String?,
    val inviteLinkToken: String?,
    val members: List<GroupMemberDTO>,
    val balances: BalanceSummaryDTO? = null, // stubbed until Phase 5
    val createdBy: UserSummaryDTO,
    val createdAt: Instant,
    val updatedAt: Instant?
) {
    constructor(group: Group, owner: User, members: List<Pair<GroupMember, User>>, inviteInfo: InviteInfo?) : this(
        id = group.id!!,
        name = group.name,
        description = group.description,
        currency = group.currency,
        status = group.status,
        endDate = group.endDate,
        inviteCode = inviteInfo?.inviteCode,
        inviteLinkToken = inviteInfo?.inviteLinkToken,
        members = members.map { GroupMemberDTO(it.first, it.second) },
        balances = null, // stubbed until Phase 5
        createdBy = UserSummaryDTO(owner),
        createdAt = group.createdAt!!,
        updatedAt = group.updatedAt
    )
}
