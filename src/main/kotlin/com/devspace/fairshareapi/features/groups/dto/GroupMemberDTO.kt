package com.devspace.fairshareapi.features.groups.dto

import com.devspace.fairshareapi.features.account.domain.User
import com.devspace.fairshareapi.features.groups.domain.GroupMember
import com.devspace.fairshareapi.features.groups.domain.GroupMemberRole
import com.devspace.fairshareapi.features.groups.domain.GroupMemberStatus
import java.math.BigDecimal
import java.time.Instant
import java.util.*

data class GroupMemberDTO(
    val userId: UUID,
    val displayName: String,
    val nickname: String?,
    val avatarUrl: String?,
    val role: GroupMemberRole,
    val status: GroupMemberStatus,
    val balance: BigDecimal = BigDecimal.ZERO, // stubbed until Phase 5
    val joinedAt: Instant?
) {
    constructor(groupMember: GroupMember, user: User) : this(
        userId = groupMember.userId,
        displayName = user.displayName,
        nickname = groupMember.nickname,
        avatarUrl = user.avatarUrl,
        role = groupMember.role,
        status = groupMember.status,
        balance = BigDecimal.ZERO, // stubbed until Phase 5
        joinedAt = groupMember.joinedAt
    )
}
