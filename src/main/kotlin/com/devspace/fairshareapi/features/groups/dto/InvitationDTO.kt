package com.devspace.fairshareapi.features.groups.dto

import com.devspace.fairshareapi.features.account.domain.User
import com.devspace.fairshareapi.features.account.dto.UserSummaryDTO
import com.devspace.fairshareapi.features.groups.domain.Invitation
import com.devspace.fairshareapi.features.groups.domain.InvitationStatus
import java.time.Instant
import java.util.*

data class InvitationDTO(
    val id: UUID,
    val groupId: UUID,
    val invitedEmail: String,
    val invitedBy: UserSummaryDTO,
    val status: InvitationStatus,
    val expiresAt: Instant,
    val createdAt: Instant
) {
    constructor(invitation: Invitation, user: User) : this(
        id = invitation.id!!,
        groupId = invitation.group.id!!,
        invitedEmail = invitation.invitedEmail,
        invitedBy = UserSummaryDTO(user),
        status = invitation.status,
        expiresAt = invitation.expiresAt,
        createdAt = invitation.createdAt!!
    )
}
