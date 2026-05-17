package com.devspace.fairshareapi.features.groups.repository

import com.devspace.fairshareapi.features.groups.domain.Group
import org.springframework.data.jpa.repository.JpaRepository
import java.util.*

interface GroupRepository : JpaRepository<Group, UUID> {
    fun existsByInviteCode(inviteCode: String): Boolean

    fun findByInviteCode(inviteCode: String): Group?

    fun findByInviteLinkToken(inviteLinkToken: String): Group?
}
