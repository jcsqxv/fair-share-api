package com.devspace.fairshareapi.features.groups.repository

import com.devspace.fairshareapi.features.groups.domain.GroupMember
import com.devspace.fairshareapi.features.groups.domain.GroupMemberStatus
import org.springframework.data.jpa.repository.JpaRepository
import java.util.*

interface GroupMemberRepository : JpaRepository<GroupMember, UUID> {

    fun findAllByStatus(status: GroupMemberStatus): List<GroupMember>

}
